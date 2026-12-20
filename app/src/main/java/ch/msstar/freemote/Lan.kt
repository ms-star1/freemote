package ch.msstar.freemote

import android.annotation.SuppressLint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Kleine Netzwerkbausteine für das Heimnetz: TLS ohne Zertifikatsprüfung (Fernseher haben selbstsignierte
 * Zertifikate), ein winziger HTTP-Client und ein WebSocket-Client. Alles läuft nur zum Fernseher im LAN.
 */
object Lan {
    /** Fernseher im Heimnetz haben selbstsignierte Zertifikate. Es gibt nichts zu prüfen, ausser dass die Gegenstelle antwortet. */
    @SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
    }

    /** Verbindet TCP (mit Zeitlimit) und setzt bei [tls] TLS 1.2 darüber. [keys] = Client-Zertifikat (Android TV). */
    fun connect(host: String, port: Int, tls: Boolean, timeoutMs: Int = 3000, keys: Array<KeyManager>? = null): Socket {
        val plain = Socket()
        try {
            plain.tcpNoDelay = true
            plain.connect(InetSocketAddress(host, port), timeoutMs)
            plain.soTimeout = timeoutMs
            if (!tls) return plain
            val ctx = SSLContext.getInstance("TLS").apply { init(keys, arrayOf(trustAll), SecureRandom()) }
            val ssl = ctx.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            ssl.enabledProtocols = ssl.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            ssl.startHandshake()
            return ssl
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e
        }
    }

    /** Ein TCP-Port offen? Für die Suche im Heimnetz. */
    fun portOpen(host: String, port: Int, timeoutMs: Int = 400): Boolean =
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }; true }.getOrDefault(false)

    class Reply(val code: Int, val body: String)

    /**
     * Einfache HTTP-Anfrage über einen Socket (HTTP/1.0, Antwort bis Verbindungsende).
     * Bewusst nicht über HttpURLConnection: Android sperrt dort unverschlüsseltes HTTP, und die Fernseher sprechen nur das.
     */
    fun http(
        method: String, url: String, body: String? = null,
        headers: Map<String, String> = emptyMap(), timeoutMs: Int = 3000,
    ): Reply {
        val u = URI(url)
        val tls = u.scheme == "https"
        val port = if (u.port > 0) u.port else if (tls) 443 else 80
        val path = (u.rawPath.ifEmpty { "/" }) + (u.rawQuery?.let { "?$it" } ?: "")
        connect(u.host, port, tls, timeoutMs).use { s ->
            val payload = body?.toByteArray(Charsets.UTF_8)
            val req = StringBuilder("$method $path HTTP/1.0\r\nHost: ${u.host}:$port\r\nConnection: close\r\nUser-Agent: Freemote\r\n")
            headers.forEach { (k, v) -> req.append("$k: $v\r\n") }
            if (payload != null) req.append("Content-Length: ${payload.size}\r\n")
            req.append("\r\n")
            s.getOutputStream().apply { write(req.toString().toByteArray() + (payload ?: ByteArray(0))); flush() }
            val raw = s.getInputStream().readBytes()
            val split = indexOf(raw, "\r\n\r\n".toByteArray())
            val head = String(raw, 0, if (split < 0) raw.size else split, Charsets.ISO_8859_1)
            val code = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val text = if (split < 0) "" else String(raw, split + 4, raw.size - split - 4, Charsets.UTF_8)
            return Reply(code, text)
        }
    }

    private fun indexOf(a: ByteArray, p: ByteArray): Int {
        outer@ for (i in 0..a.size - p.size) {
            for (j in p.indices) if (a[i + j] != p[j]) continue@outer
            return i
        }
        return -1
    }

    /** Wake-on-LAN: Magic Packet an den Broadcast. Weckt viele Fernseher aus dem Netzwerk-Standby. */
    fun wake(mac: String): Boolean {
        val bytes = parseMac(mac) ?: return false
        val packet = ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { bytes[it % 6] }
        return runCatching {
            java.net.DatagramSocket().use { s ->
                s.broadcast = true
                for (port in intArrayOf(9, 7)) {
                    s.send(java.net.DatagramPacket(packet, packet.size, java.net.InetAddress.getByName("255.255.255.255"), port))
                }
            }
            true
        }.getOrDefault(false)
    }

    fun parseMac(mac: String): ByteArray? {
        val parts = mac.trim().split(':', '-')
        if (parts.size != 6) return null
        return runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
    }
}

/**
 * Minimaler WebSocket-Client (RFC 6455): Text senden und empfangen, Ping beantworten.
 * Reicht für die Fernseher-Protokolle; keine Kompression, keine Erweiterungen.
 */
class WsClient private constructor(private val socket: Socket) : AutoCloseable {
    /** Empfangene Textnachrichten. Der Kanal wird geschlossen, wenn die Verbindung endet. */
    val messages = Channel<String>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val out = socket.getOutputStream()
    private val rnd = SecureRandom()
    @Volatile var open = true; private set

    private fun startReader(input: InputStream) {
        scope.launch {
            try {
                val text = StringBuilder()
                while (true) {
                    val b0 = input.read(); if (b0 < 0) break
                    val b1 = input.read(); if (b1 < 0) break
                    val fin = b0 and 0x80 != 0
                    val op = b0 and 0x0F
                    var len = (b1 and 0x7F).toLong()
                    if (len == 126L) len = (readN(input, 2).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) })
                    else if (len == 127L) len = (readN(input, 8).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) })
                    val mask = if (b1 and 0x80 != 0) readN(input, 4) else null
                    if (len > 8_000_000) break
                    val data = readN(input, len.toInt())
                    if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                    when (op) {
                        0x1, 0x0 -> {
                            if (op == 0x1) text.setLength(0)
                            text.append(String(data, Charsets.UTF_8))
                            if (fin) { messages.trySend(text.toString()); text.setLength(0) }
                        }
                        0x8 -> break
                        0x9 -> frame(0xA, data)
                    }
                }
            } catch (_: Exception) {
            } finally {
                open = false
                messages.close()
                runCatching { socket.close() }
            }
        }
    }

    private fun readN(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r < 0) throw java.io.EOFException()
            off += r
        }
        return buf
    }

    @Synchronized
    private fun frame(op: Int, payload: ByteArray) {
        val o = ByteArrayOutputStream()
        o.write(0x80 or op)
        when {
            payload.size < 126 -> o.write(0x80 or payload.size)
            payload.size < 65536 -> { o.write(0x80 or 126); o.write(payload.size shr 8); o.write(payload.size and 0xFF) }
            else -> { o.write(0x80 or 127); for (i in 7 downTo 0) o.write(((payload.size.toLong() shr (8 * i)) and 0xFF).toInt()) }
        }
        val mask = ByteArray(4).also { rnd.nextBytes(it) }
        o.write(mask)
        for (i in payload.indices) o.write(payload[i].toInt() xor mask[i % 4].toInt())
        out.write(o.toByteArray())
        out.flush()
    }

    /** false = Verbindung weg. */
    fun send(text: String): Boolean = try {
        if (!open) false else { frame(0x1, text.toByteArray(Charsets.UTF_8)); true }
    } catch (e: Exception) { open = false; false }

    override fun close() {
        open = false
        runCatching { frame(0x8, byteArrayOf()) }
        runCatching { socket.close() }
        scope.cancel()
        messages.close()
    }

    companion object {
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        suspend fun connect(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 4000): WsClient =
            withContext(Dispatchers.IO) {
                val u = URI(url)
                val tls = u.scheme == "wss"
                val port = if (u.port > 0) u.port else if (tls) 443 else 80
                val socket = Lan.connect(u.host, port, tls, timeoutMs)
                try {
                    val key = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
                    val path = (u.rawPath.ifEmpty { "/" }) + (u.rawQuery?.let { "?$it" } ?: "")
                    val req = StringBuilder("GET $path HTTP/1.1\r\nHost: ${u.host}:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n")
                    req.append("Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n")
                    headers.forEach { (k, v) -> req.append("$k: $v\r\n") }
                    req.append("\r\n")
                    socket.getOutputStream().apply { write(req.toString().toByteArray()); flush() }
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val c = input.read(); if (c < 0) throw java.io.EOFException("Verbindung beendet")
                        head.append(c.toChar())
                        if (head.length > 8192) throw java.io.IOException("Antwort zu lang")
                    }
                    val lines = head.lines()
                    if (lines.first().split(' ').getOrNull(1) != "101") throw java.io.IOException("Kein WebSocket: ${lines.first()}")
                    val expected = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray()))
                    val accept = lines.firstOrNull { it.startsWith("Sec-WebSocket-Accept:", ignoreCase = true) }?.substringAfter(':')?.trim()
                    if (accept != expected) throw java.io.IOException("Falsche WebSocket-Antwort")
                    socket.soTimeout = 0
                    WsClient(socket).also { it.startReader(input) }
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    throw e
                }
            }
    }
}
