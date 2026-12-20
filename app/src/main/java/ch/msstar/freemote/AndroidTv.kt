package ch.msstar.freemote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLSocket

/** Kleinster Protobuf-Leser/-Schreiber, nur was das Android-TV-Protokoll braucht (Zahlen, Text, Bytes, Unter-Nachrichten). */
object Pb {
    class Writer {
        private val out = ByteArrayOutputStream()
        private fun varint(v0: Long) {
            var v = v0
            while (v and 0x7F.inv().toLong() != 0L) { out.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
            out.write(v.toInt())
        }
        fun int(field: Int, v: Long) = apply { varint(field.toLong() shl 3); varint(v) }
        fun int(field: Int, v: Int) = int(field, v.toLong())
        fun bytes(field: Int, b: ByteArray) = apply { varint((field.toLong() shl 3) or 2); varint(b.size.toLong()); out.write(b) }
        fun string(field: Int, s: String) = bytes(field, s.toByteArray())
        fun msg(field: Int, f: Writer.() -> Unit) = bytes(field, Writer().apply(f).toByteArray())
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    class Msg(private val fields: Map<Int, List<Any>>) {
        fun int(f: Int): Long? = fields[f]?.firstOrNull() as? Long
        fun bytes(f: Int): ByteArray? = fields[f]?.firstOrNull() as? ByteArray
        fun msg(f: Int): Msg? = bytes(f)?.let(::parse)
        fun has(f: Int) = fields.containsKey(f)
    }

    fun parse(b: ByteArray): Msg {
        val map = HashMap<Int, MutableList<Any>>()
        var i = 0
        fun varint(): Long {
            var shift = 0; var v = 0L
            while (true) {
                val c = b[i++].toInt() and 0xFF
                v = v or ((c and 0x7F).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
        while (i < b.size) {
            val tag = varint()
            val field = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> map.getOrPut(field) { ArrayList() } += varint()
                2 -> { val n = varint().toInt(); map.getOrPut(field) { ArrayList() } += b.copyOfRange(i, i + n); i += n }
                1 -> i += 8
                5 -> i += 4
                else -> break
            }
        }
        return Msg(map)
    }

    /** Länge (varint) + Nachricht, so verschickt Android TV seine Nachrichten. */
    fun frame(payload: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        var n = payload.size
        while (n > 0x7F) { o.write((n and 0x7F) or 0x80); n = n ushr 7 }
        o.write(n)
        o.write(payload)
        return o.toByteArray()
    }

    fun readFrame(input: InputStream): ByteArray {
        var n = 0; var shift = 0
        while (true) {
            val c = input.read(); if (c < 0) throw java.io.EOFException()
            n = n or ((c and 0x7F) shl shift)
            if (c and 0x80 == 0) break
            shift += 7
        }
        val buf = ByteArray(n)
        var off = 0
        while (off < n) { val r = input.read(buf, off, n - off); if (r < 0) throw java.io.EOFException(); off += r }
        return buf
    }
}

/** Eigenes Zertifikat der App für Android TV (im Android-Schlüsselspeicher; der Fernseher merkt sich es beim Koppeln). */
object AtvIdentity {
    private const val ALIAS = "freemote_atv"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun keyManagers(): Array<KeyManager> {
        val ks = store()
        if (!ks.containsAlias(ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_NONE)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(javax.security.auth.x500.X500Principal("CN=freemote"))
                .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
                .setCertificateNotBefore(java.util.Date(System.currentTimeMillis() - 86_400_000L))
                .setCertificateNotAfter(java.util.Date(System.currentTimeMillis() + 20L * 365 * 86_400_000L))
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        }
        return KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store(), null) }.keyManagers
    }

    fun publicKey(): RSAPublicKey = (store().getCertificate(ALIAS) as X509Certificate).publicKey as RSAPublicKey
}

/** Kopplung mit Android TV: Der Fernseher zeigt einen 6-stelligen Code, den die App zurückschickt. */
class AtvPairing(private val host: String) : AutoCloseable {
    private var socket: Socket? = null
    private var server: RSAPublicKey? = null

    private fun outer(status: Int = 200, f: Pb.Writer.() -> Unit): ByteArray =
        Pb.frame(Pb.Writer().int(1, 2).int(2, status).apply(f).toByteArray())

    private fun read(): Pb.Msg {
        val m = Pb.parse(Pb.readFrame(socket!!.getInputStream()))
        if ((m.int(2) ?: 200L) != 200L) throw NetException("denied")
        return m
    }

    /** Schritte bis der Fernseher den Code anzeigt. */
    suspend fun start(): Unit = withContext(Dispatchers.IO) {
        try {
            val s = Lan.connect(host, 6467, true, 5000, AtvIdentity.keyManagers())
            socket = s
            s.soTimeout = 60_000
            server = ((s as SSLSocket).session.peerCertificates[0] as X509Certificate).publicKey as RSAPublicKey
            val o = s.getOutputStream()
            o.write(outer { msg(10) { string(1, "androidtv-remote"); string(2, "Freemote") } }); o.flush()
            read() // 11: Anfrage bestätigt
            o.write(outer { msg(20) { msg(1) { int(1, 3); int(2, 6) }; int(3, 1) } }); o.flush()
            read() // 20: Optionen des Fernsehers
            o.write(outer { msg(30) { msg(1) { int(1, 3); int(2, 6) }; int(2, 1) } }); o.flush()
            read() // 31: Konfiguration bestätigt, jetzt zeigt der Fernseher den Code
        } catch (e: NetException) { close(); throw e }
        catch (e: Exception) { close(); throw NetException("unreachable") }
    }

    /** Schickt den Code zurück. true = gekoppelt. */
    suspend fun finish(code: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val secret = secret(AtvIdentity.publicKey(), server ?: return@withContext false, code.trim()) ?: return@withContext false
            val o = socket!!.getOutputStream()
            o.write(outer { msg(40) { bytes(1, secret) } }); o.flush()
            read().has(41)
        } catch (e: Exception) { false } finally { close() }
    }

    override fun close() { runCatching { socket?.close() }; socket = null }

    companion object {
        private fun hexBytes(n: BigInteger): ByteArray {
            var h = n.toString(16).uppercase()
            if (h.length % 2 == 1) h = "0$h"
            return ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        /** SHA-256 über beide öffentlichen Schlüssel und die letzten 4 Zeichen des Codes; das erste Code-Byte ist die Prüfsumme. */
        fun secret(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray? {
            if (code.length != 6 || !code.all { it in "0123456789abcdefABCDEF" }) return null
            val raw = ByteArray(3) { code.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            val md = MessageDigest.getInstance("SHA-256")
            md.update(hexBytes(client.modulus)); md.update(hexBytes(client.publicExponent))
            md.update(hexBytes(server.modulus)); md.update(hexBytes(server.publicExponent))
            md.update(raw.copyOfRange(1, 3))
            val hash = md.digest()
            return if (hash[0] == raw[0]) hash else null // falscher Code → Prüfsumme passt nicht
        }
    }
}

/** Android TV Remote v2 (Sony, Philips, TCL, Hisense, Grundig u. a.): TLS mit Client-Zertifikat auf Port 6466. */
class AndroidTvDriver(link: NetLink) : TvDriver(link) {
    private var socket: Socket? = null
    private var scope: CoroutineScope? = null
    private val lock = Mutex()
    @Volatile private var ready = false

    override fun supports(key: Key) = key in KEYS || key in APPS

    override suspend fun connect(pairing: Boolean) { lock.withLock { open() } }

    private fun write(b: ByteArray) { socket?.getOutputStream()?.apply { write(Pb.frame(b)); flush() } }

    private suspend fun open() {
        if (socket?.isClosed == false && ready) return
        close()
        val s = try { withContext(Dispatchers.IO) { Lan.connect(link.host, 6466, true, 4000, AtvIdentity.keyManagers()).also { it.soTimeout = 0 } } }
            catch (e: Exception) { throw NetException("unreachable") }
        socket = s
        ready = false
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        sc.launch {
            try {
                val input = s.getInputStream()
                while (true) {
                    val m = Pb.parse(Pb.readFrame(input))
                    when {
                        m.has(1) -> write(Pb.Writer().msg(1) {
                            int(1, 622)
                            msg(2) { string(1, "Freemote"); string(2, "Freemote"); int(3, 1); string(4, "1"); string(5, "ch.msstar.freemote"); string(6, "1.2.0") }
                        }.toByteArray())
                        m.has(2) -> write(Pb.Writer().msg(2) { int(1, 622) }.toByteArray())
                        m.has(8) -> write(Pb.Writer().msg(9) { int(1, m.msg(8)?.int(1) ?: 1L) }.toByteArray())
                        m.has(40) -> ready = true
                    }
                }
            } catch (_: Exception) {
            } finally { ready = false; runCatching { s.close() } }
        }
        for (i in 0 until 40) { if (ready) return; delay(100) }
        if (!ready) { close(); throw NetException("denied") } // nicht gekoppelt: Fernseher schliesst gleich wieder
    }

    override suspend fun send(key: Key): Boolean {
        for (attempt in 0..1) {
            try {
                lock.withLock {
                    open()
                    val msg = APPS[key]?.let { Pb.Writer().msg(90) { string(1, it) } }
                        ?: KEYS[key]?.let { code -> Pb.Writer().msg(10) { int(1, code); int(2, 3) } }
                        ?: return false
                    withContext(Dispatchers.IO) { write(msg.toByteArray()) }
                }
                return true
            } catch (e: Exception) { close() }
        }
        return false
    }

    override fun close() {
        ready = false
        scope?.cancel(); scope = null
        runCatching { socket?.close() }; socket = null
    }

    companion object {
        /** Android-KeyEvent-Codes. */
        val KEYS = mapOf(
            Key.POWER to 26, Key.VOL_UP to 24, Key.VOL_DOWN to 25, Key.MUTE to 164, Key.CH_UP to 166, Key.CH_DOWN to 167,
            Key.UP to 19, Key.DOWN to 20, Key.LEFT to 21, Key.RIGHT to 22, Key.OK to 23,
            Key.BACK to 4, Key.EXIT to 4, Key.HOME to 3, Key.MENU to 82, Key.INFO to 165, Key.GUIDE to 172, Key.SOURCE to 178,
            Key.TEXT to 233, Key.SUBTITLE to 175, Key.LIST to 229,
            Key.PLAY to 126, Key.PAUSE to 127, Key.PLAY_PAUSE to 85, Key.STOP to 86, Key.REW to 89, Key.FF to 90,
            Key.RED to 183, Key.GREEN to 184, Key.YELLOW to 185, Key.BLUE to 186,
        ) + Key.digits.associateWith { 7 + it.digit!!.toInt() }
        val APPS = mapOf(Key.NETFLIX to "https://www.netflix.com", Key.YOUTUBE to "https://www.youtube.com", Key.PRIME to "https://app.primevideo.com")
    }
}
