package ch.msstar.freemote

/**
 * IR-Signale und ihre Umwandlung in Pulsfolgen für [android.hardware.ConsumerIrManager].
 *
 * Eine Pulsfolge ist eine Liste von Dauern in Mikrosekunden, abwechselnd
 * "Licht an" (mark) und "Licht aus" (space), beginnend und endend mit mark.
 * Adresse/Befehl folgen der Schreibweise der Flipper-IRDB.
 */
enum class Protocol(val carrier: Int) {
    Samsung32(38_000), NEC(38_000), NECext(38_000), Kaseikyo(37_000),
    SIRC(40_000), SIRC15(40_000), SIRC20(40_000), RC5(36_000), RC5X(36_000), RC6(36_000), RCA(56_000),
}

sealed interface Signal {
    data class Parsed(val protocol: Protocol, val address: Long, val command: Long) : Signal
    class Raw(val carrier: Int, val pattern: IntArray) : Signal
}

/** Fertiger Sendeauftrag. [period] = Abstand bis zum nächsten Rahmen beim Gedrückthalten (µs). */
class IrFrame(val carrier: Int, val pattern: IntArray, val period: Int) {
    val durationUs: Long get() = pattern.sumOf { it.toLong() }
}

/** Baut Pulsfolgen; gleiche Pegel hintereinander werden zusammengefasst. */
internal class Pulses {
    private val list = ArrayList<Int>()
    private var lastMark = false

    fun mark(us: Int) = add(us, true)
    fun space(us: Int) = add(us, false)

    private fun add(us: Int, isMark: Boolean) {
        if (us <= 0) return
        if (list.isEmpty()) {
            if (!isMark) return // muss mit Licht an beginnen
            list += us; lastMark = true; return
        }
        if (isMark == lastMark) list[list.size - 1] += us else { list += us; lastMark = isMark }
    }

    /** Füllt mit Pause auf, bis seit Beginn [totalUs] vergangen sind. */
    fun padTo(totalUs: Int) { space(totalUs - list.sum()) }

    fun build(): IntArray {
        if (list.isNotEmpty() && !lastMark) list.removeAt(list.size - 1)
        return list.toIntArray()
    }
}

object IrEncoder {

    /** [toggle] wechselt bei RC5/RC6 pro neuem Tastendruck, beim Halten bleibt er gleich. */
    fun encode(signal: Signal, toggle: Boolean = false): IrFrame = when (signal) {
        is Signal.Raw -> IrFrame(signal.carrier, signal.pattern, signal.pattern.sum() + 40_000)
        is Signal.Parsed -> encode(signal.protocol, signal.address, signal.command, toggle)
    }

    fun encode(p: Protocol, address: Long, command: Long, toggle: Boolean = false): IrFrame {
        val a = address.toInt()
        val c = command.toInt()
        return when (p) {
            Protocol.NEC -> nec(bytesOf(a, a.inv(), c, c.inv()), p)
            Protocol.NECext -> nec(bytesOf(a, a shr 8, c, c shr 8), p)
            Protocol.Samsung32 -> {
                val b = Pulses()
                b.mark(4500); b.space(4500)
                lsbBytes(b, bytesOf(a, a, c, c.inv()), 560, 560, 1690)
                b.mark(560)
                IrFrame(p.carrier, b.build(), 108_000)
            }
            Protocol.Kaseikyo -> kaseikyo(a, c, p)
            Protocol.SIRC -> sirc(a, c, 12, p)
            Protocol.SIRC15 -> sirc(a, c, 15, p)
            Protocol.SIRC20 -> sirc(a, c, 20, p)
            Protocol.RC5, Protocol.RC5X -> rc5(a, c, toggle, p)
            Protocol.RC6 -> rc6(a, c, toggle, p)
            Protocol.RCA -> {
                val b = Pulses()
                b.mark(4000); b.space(4000)
                val bits = ((a and 0xF) shl 20) or ((c and 0xFF) shl 12) or ((a.inv() and 0xF) shl 8) or (c.inv() and 0xFF)
                for (i in 23 downTo 0) { b.mark(500); b.space(if ((bits shr i) and 1 == 1) 2000 else 1000) }
                b.mark(500)
                IrFrame(p.carrier, b.build(), 64_000)
            }
        }
    }

    private fun bytesOf(vararg v: Int) = IntArray(v.size) { v[it] and 0xFF }

    private fun lsbBytes(b: Pulses, bytes: IntArray, mark: Int, zero: Int, one: Int) {
        for (byte in bytes) for (i in 0 until 8) {
            b.mark(mark); b.space(if ((byte shr i) and 1 == 1) one else zero)
        }
    }

    private fun nec(bytes: IntArray, p: Protocol): IrFrame {
        val b = Pulses()
        b.mark(9000); b.space(4500)
        lsbBytes(b, bytes, 560, 560, 1690)
        b.mark(560)
        return IrFrame(p.carrier, b.build(), 108_000)
    }

    /** Panasonic/Kaseikyo, 48 Bit. Aufbau wie im Flipper-Encoder. */
    private fun kaseikyo(address: Int, command: Int, p: Protocol): IrFrame {
        val id = (address ushr 24) and 3
        val vendor = (address ushr 8) and 0xFFFF
        val genre1 = (address ushr 4) and 0xF
        val genre2 = address and 0xF
        val d = IntArray(6)
        d[0] = vendor and 0xFF
        d[1] = vendor ushr 8
        var parity = d[0] xor d[1]
        parity = (parity and 0xF) xor (parity ushr 4)
        d[2] = (parity and 0xF) or (genre1 shl 4)
        d[3] = (genre2 and 0xF) or ((command and 0xF) shl 4)
        d[4] = (id shl 6) or ((command ushr 4) and 0x3F)
        d[5] = d[2] xor d[3] xor d[4]
        val b = Pulses()
        b.mark(3456); b.space(1728)
        lsbBytes(b, d, 432, 432, 1296)
        b.mark(432)
        return IrFrame(p.carrier, b.build(), 130_000)
    }

    /** Sony: Befehl (7 Bit) + Adresse, LSB zuerst. Sony verlangt drei Rahmen à 45 ms. */
    private fun sirc(address: Int, command: Int, bits: Int, p: Protocol): IrFrame {
        val data = (command and 0x7F).toLong() or (address.toLong() shl 7)
        val b = Pulses()
        repeat(3) { n ->
            b.padTo(n * 45_000)
            b.mark(2400); b.space(600)
            for (i in 0 until bits) { b.mark(if ((data shr i) and 1L == 1L) 1200 else 600); b.space(600) }
        }
        return IrFrame(p.carrier, b.build(), 135_000)
    }

    /** Philips RC5 (Manchester, 889 µs): 1 = aus→an, 0 = an→aus. */
    private fun rc5(address: Int, command: Int, toggle: Boolean, p: Protocol): IrFrame {
        val t = 889
        val field = (command shr 6) and 1 == 0
        val bits = ArrayList<Boolean>()
        bits += true; bits += field; bits += toggle
        for (i in 4 downTo 0) bits += (address shr i) and 1 == 1
        for (i in 5 downTo 0) bits += (command shr i) and 1 == 1
        val b = Pulses()
        for (bit in bits) if (bit) { b.space(t); b.mark(t) } else { b.mark(t); b.space(t) }
        return IrFrame(p.carrier, b.build(), 113_792)
    }

    /** Philips RC6 Modus 0 (444 µs): 1 = an→aus, 0 = aus→an, Toggle-Bit doppelt lang. */
    private fun rc6(address: Int, command: Int, toggle: Boolean, p: Protocol): IrFrame {
        val t = 444
        val b = Pulses()
        fun bit(v: Boolean, len: Int = t) { if (v) { b.mark(len); b.space(len) } else { b.space(len); b.mark(len) } }
        b.mark(6 * t); b.space(2 * t)
        bit(true)
        repeat(3) { bit(false) }
        bit(toggle, 2 * t)
        for (i in 7 downTo 0) bit((address shr i) and 1 == 1)
        for (i in 7 downTo 0) bit((command shr i) and 1 == 1)
        return IrFrame(p.carrier, b.build(), 107_000)
    }
}
