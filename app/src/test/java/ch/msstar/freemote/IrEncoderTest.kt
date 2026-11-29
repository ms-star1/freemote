package ch.msstar.freemote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IrEncoderTest {

    /** Liest die Bits in Senderichtung (erstes Bit = höchstes), so wie Code-Listen sie als Hex schreiben. */
    private fun pulseDistanceHex(p: IntArray, bits: Int, threshold: Int): Long {
        var v = 0L
        for (i in 0 until bits) {
            val space = p[3 + 2 * i]
            v = (v shl 1) or (if (space > threshold) 1L else 0L)
        }
        return v
    }

    private fun checkWellFormed(f: IrFrame) {
        assertTrue("ungerade Länge (endet mit Puls)", f.pattern.size % 2 == 1)
        assertTrue("alle Dauern > 0", f.pattern.all { it > 0 })
        assertTrue("unter 2 s", f.durationUs < 2_000_000)
    }

    @Test fun samsungPowerMatchesKnownCode() {
        // Samsung Ein/Aus ist in Code-Listen als E0E040BF bekannt (Gerät 7, Befehl 2)
        val f = IrEncoder.encode(Protocol.Samsung32, 7, 2)
        checkWellFormed(f)
        assertEquals(38_000, f.carrier)
        assertEquals(4500, f.pattern[0]); assertEquals(4500, f.pattern[1])
        assertEquals(2 + 64 + 1, f.pattern.size)
        assertEquals(0xE0E040BFL, pulseDistanceHex(f.pattern, 32, 1000))
    }

    @Test fun lgPowerMatchesKnownCode() {
        // LG Ein/Aus: 20DF10EF (NEC, Gerät 4, Befehl 8)
        val f = IrEncoder.encode(Protocol.NEC, 4, 8)
        checkWellFormed(f)
        assertEquals(9000, f.pattern[0]); assertEquals(4500, f.pattern[1])
        assertEquals(0x20DF10EFL, pulseDistanceHex(f.pattern, 32, 1000))
    }

    @Test fun necExtUsesBothAddressBytes() {
        // TCL: NECext 0xC7EA / 0xE817 -> Bytes EA C7 17 E8
        val f = IrEncoder.encode(Protocol.NECext, 0xC7EA, 0xE817)
        var bytes = 0L
        for (i in 0 until 32) if (f.pattern[3 + 2 * i] > 1000) bytes = bytes or (1L shl i)
        assertEquals(0xE817C7EAL, bytes)
    }

    @Test fun panasonicPowerMatchesKnownBytes() {
        // Panasonic Ein/Aus: 02 20 80 00 3D BD
        val f = IrEncoder.encode(Protocol.Kaseikyo, 0x200280, 976)
        checkWellFormed(f)
        assertEquals(2 + 96 + 1, f.pattern.size)
        val d = IntArray(6)
        for (i in 0 until 48) if (f.pattern[3 + 2 * i] > 800) d[i / 8] = d[i / 8] or (1 shl (i % 8))
        assertArrayEquals(intArrayOf(0x02, 0x20, 0x80, 0x00, 0x3D, 0xBD), d)
    }

    @Test fun sonySendsThreeFramesOf45ms() {
        val f = IrEncoder.encode(Protocol.SIRC, 1, 21) // Sony Ein/Aus
        checkWellFormed(f)
        assertEquals(40_000, f.carrier)
        // Header 2400 kommt dreimal vor, Abstand je 45 ms
        val starts = ArrayList<Long>(); var t = 0L
        f.pattern.forEachIndexed { i, d -> if (i % 2 == 0 && d == 2400) starts += t; t += d }
        assertEquals(3, starts.size)
        assertEquals(45_000L, starts[1] - starts[0])
        // Befehl 21 = 0010101 LSB zuerst: 1,0,1,0,1,0,0, Adresse 1: 1,0,0,0,0
        val marks = (0 until 12).map { f.pattern[2 + 2 * it] == 1200 }
        assertEquals(listOf(true, false, true, false, true, false, false, true, false, false, false, false), marks)
    }

    @Test fun rc5IsManchesterAndToggles() {
        val a = IrEncoder.encode(Protocol.RC5, 0, 12, toggle = false)
        val b = IrEncoder.encode(Protocol.RC5, 0, 12, toggle = true)
        checkWellFormed(a); checkWellFormed(b)
        assertTrue(a.pattern.all { it == 889 || it == 1778 })
        // 14 Bits à 1778 µs; die führende Pause (Startbit) und die Schlusspause (Befehl endet auf 0) fallen weg
        assertEquals(14 * 1778L - 889 - 889, a.durationUs)
        assertTrue(!a.pattern.contentEquals(b.pattern))
    }

    @Test fun rc6HasLeaderAndValidTimings() {
        val f = IrEncoder.encode(Protocol.RC6, 0, 12)
        checkWellFormed(f)
        assertEquals(2664, f.pattern[0]); assertEquals(888, f.pattern[1])
        assertTrue(f.pattern.drop(2).all { it % 444 == 0 && it in 444..1332 })
    }

    @Test fun rcaFrame() {
        val f = IrEncoder.encode(Protocol.RCA, 15, 42)
        checkWellFormed(f)
        assertEquals(2 + 48 + 1, f.pattern.size)
    }

    @Test fun allShippedCodesEncode() {
        val text = File("src/main/assets/codes.txt").readText()
        val brands = CodeDb.parse(text)
        assertEquals(listOf("Samsung", "LG", "Sony", "Philips", "Panasonic", "TCL", "Hisense", "Grundig"), brands.map { it.name })
        var n = 0
        for (b in brands) {
            assertTrue("${b.name} hat Code-Sätze", b.sets.isNotEmpty())
            for (s in b.sets) {
                assertTrue("${s.id} hat Ein/Aus", s.has(Key.POWER))
                for ((_, sig) in s.keys) {
                    val f = IrEncoder.encode(sig)
                    checkWellFormed(f)
                    assertTrue(f.carrier in 30_000..60_000)
                    n++
                }
            }
        }
        assertTrue("genug Codes: $n", n > 700)
        // Samsung-Satz 1 = die klassische Belegung
        val s1 = brands[0].sets[0]
        assertEquals(Signal.Parsed(Protocol.Samsung32, 7, 2), s1.keys[Key.POWER])
        assertEquals(Signal.Parsed(Protocol.Samsung32, 7, 7), s1.keys[Key.VOL_UP])
    }

}
