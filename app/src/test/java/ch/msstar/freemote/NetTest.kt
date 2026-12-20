package ch.msstar.freemote

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlin.concurrent.thread

class NetTest {
    /** Mini-Server: Handschlag, dann echot er jede Textnachricht als "echo:<text>" und schickt vorab eine Begrüssung. */
    private fun wsServer(onClient: (InputStream, OutputStream) -> Unit): ServerSocket {
        val ss = ServerSocket(0)
        thread(isDaemon = true) {
            val s = ss.accept()
            val i = s.getInputStream(); val o = s.getOutputStream()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(i.read().toChar())
            val key = Regex("Sec-WebSocket-Key: (.*)\r\n").find(head)!!.groupValues[1]
            val acc = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
            o.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $acc\r\n\r\n".toByteArray()); o.flush()
            onClient(i, o)
        }
        return ss
    }

    private fun serverFrame(o: OutputStream, text: String) {
        val b = text.toByteArray()
        o.write(0x81)
        if (b.size < 126) o.write(b.size) else { o.write(126); o.write(b.size shr 8); o.write(b.size and 0xFF) }
        o.write(b); o.flush()
    }

    private fun readClientFrame(i: InputStream): String {
        i.read()
        var len = i.read() and 0x7F
        if (len == 126) len = (i.read() shl 8) or i.read()
        val mask = ByteArray(4) { i.read().toByte() }
        val d = ByteArray(len) { (i.read() xor mask[it % 4].toInt()).toByte() }
        return String(d)
    }

    @Test fun webSocketRoundTrip() = runBlocking {
        val long = "x".repeat(300)
        val ss = wsServer { i, o ->
            serverFrame(o, "hallo")
            repeat(2) { serverFrame(o, "echo:" + readClientFrame(i)) }
        }
        val ws = WsClient.connect("ws://127.0.0.1:${ss.localPort}/pfad?x=1")
        assertEquals("hallo", withTimeout(3000) { ws.messages.receive() })
        assertTrue(ws.send("eins"))
        assertEquals("echo:eins", withTimeout(3000) { ws.messages.receive() })
        assertTrue(ws.send(long))
        assertEquals("echo:$long", withTimeout(3000) { ws.messages.receive() })
        ws.close(); ss.close()
    }

    @Test fun webSocketRejectsPlainHttp() = runBlocking {
        val ss = ServerSocket(0)
        thread(isDaemon = true) { val s = ss.accept(); s.getInputStream().read(); s.getOutputStream().write("HTTP/1.1 404 Not Found\r\n\r\n".toByteArray()); s.close() }
        val r = runCatching { WsClient.connect("ws://127.0.0.1:${ss.localPort}/") }
        assertTrue(r.isFailure); ss.close()
    }

    @Test fun httpClientReadsStatusAndBody() {
        val ss = ServerSocket(0)
        var request = ""
        thread(isDaemon = true) {
            val s = ss.accept()
            val buf = ByteArray(4096); val n = s.getInputStream().read(buf)
            request = String(buf, 0, n)
            s.getOutputStream().write("HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\n\r\n{\"ok\":true}".toByteArray()); s.close()
        }
        val r = Lan.http("POST", "http://127.0.0.1:${ss.localPort}/6/input/key", """{"key":"Standby"}""", mapOf("X-Auth-PSK" to "0000"))
        assertEquals(200, r.code); assertEquals("""{"ok":true}""", r.body)
        assertTrue(request.startsWith("POST /6/input/key HTTP/1.0"))
        assertTrue(request.contains("X-Auth-PSK: 0000")); assertTrue(request.endsWith("""{"key":"Standby"}"""))
        ss.close()
    }

    @Test fun protobufRoundTrip() {
        val b = Pb.Writer().int(1, 622).msg(2) { string(1, "Freemote"); int(3, 1) }.int(5, 300).toByteArray()
        val m = Pb.parse(b)
        assertEquals(622L, m.int(1)); assertEquals(300L, m.int(5))
        assertEquals(1L, m.msg(2)!!.int(3)); assertEquals("Freemote", String(m.msg(2)!!.bytes(1)!!))
        assertNull(m.int(9))
        // Bekannte Bytes: Feld 1 = 150 → 08 96 01
        assertArrayEquals(byteArrayOf(0x08, 0x96.toByte(), 0x01), Pb.Writer().int(1, 150).toByteArray())
    }

    @Test fun protobufFrames() {
        val payload = ByteArray(200) { it.toByte() }
        val f = Pb.frame(payload)
        assertEquals(2 + 200, f.size)
        assertArrayEquals(payload, Pb.readFrame(f.inputStream()))
    }

    @Test fun androidTvPairingSecret() {
        val g = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val c = g.generateKeyPair().public as RSAPublicKey
        val s = g.generateKeyPair().public as RSAPublicKey
        // Prüfsumme: erstes Code-Byte = erstes Hash-Byte. Den passenden Code ausrechnen, dann muss er angenommen werden.
        fun hex(n: BigInteger) = n.toString(16).let { if (it.length % 2 == 1) "0$it" else it }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val md = MessageDigest.getInstance("SHA-256")
        listOf(c.modulus, c.publicExponent, s.modulus, s.publicExponent).forEach { md.update(hex(it)) }
        md.update(byteArrayOf(0x1A, 0x2B))
        val h = md.digest()
        val code = "%02X1A2B".format(h[0].toInt() and 0xFF)
        assertArrayEquals(h, AtvPairing.secret(c, s, code))
        val wrong = "%02X1A2B".format((h[0].toInt() + 1) and 0xFF)
        assertNull(AtvPairing.secret(c, s, wrong))
        assertNull(AtvPairing.secret(c, s, "12345")) // zu kurz
        assertNull(AtvPairing.secret(c, s, "12ZZ56")) // kein Hex
    }

    @Test fun macParsing() {
        assertArrayEquals(byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xAB.toByte()), Lan.parseMac("01:23:45:67:89:AB"))
        assertNull(Lan.parseMac("blabla"))
    }

    @Test fun everyProtocolCoversTheBasics() {
        val basics = listOf(Key.VOL_UP, Key.VOL_DOWN, Key.MUTE, Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT, Key.OK, Key.BACK)
        for (p in NetProto.entries) {
            val d = NetDrivers.create(NetLink(p, "127.0.0.1"))
            for (k in basics) assertTrue("$p ohne $k", d.supports(k))
            assertTrue("$p ohne Power", d.supports(Key.POWER))
        }
    }

    @Test fun protocolIdsAreUnique() {
        assertEquals(NetProto.entries.size, NetProto.entries.map { it.id }.toSet().size)
        assertNotNull(NetProto.of("samsung"))
    }

    @Test fun hostsOfNetwork() {
        val h = NetScan.hostsOf("192.168.0.23")
        assertEquals(253, h.size); assertTrue("192.168.0.14" in h); assertTrue("192.168.0.23" !in h)
    }
}
