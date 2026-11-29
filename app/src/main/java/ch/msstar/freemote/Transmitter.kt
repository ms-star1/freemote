package ch.msstar.freemote

import android.content.Context
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Sendet über den eingebauten IR-Blaster. Ein eigener Thread, damit nichts parallel sendet. */
class Transmitter(context: Context) {
    private val ir: ConsumerIrManager? = context.getSystemService(ConsumerIrManager::class.java)
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }
    private val irThread = Executors.newSingleThreadExecutor { Thread(it, "ir").apply { isDaemon = true } }
        .asCoroutineDispatcher()

    val hasEmitter: Boolean = runCatching { ir?.hasIrEmitter() == true }.getOrDefault(false)

    /** Unterstützte Trägerfrequenzen, z. B. "30–60 kHz". */
    val frequencies: String = runCatching {
        ir?.carrierFrequencies?.joinToString { "${it.minFrequency / 1000}–${it.maxFrequency / 1000} kHz" }
    }.getOrNull().orEmpty()

    private var toggle = false

    /** Neuer Tastendruck (für RC5/RC6 wechselt das Toggle-Bit). */
    fun newPress() { toggle = !toggle }

    /** Sendet einen Rahmen und wartet, bis er draussen ist. false = kein Sender/Fehler. */
    suspend fun send(signal: Signal): Boolean {
        val frame = IrEncoder.encode(signal, toggle)
        val manager = ir ?: return false
        if (!hasEmitter) return false
        return withContext(irThread) {
            try {
                manager.transmit(supportedCarrier(manager, frame.carrier), frame.pattern)
                true
            } catch (e: Exception) {
                Log.w("Freemote", "IR senden fehlgeschlagen", e)
                false
            }
        }
    }

    /** Liegt die Frequenz ausserhalb, die nächste unterstützte nehmen (Empfänger sind tolerant). */
    private fun supportedCarrier(m: ConsumerIrManager, hz: Int): Int {
        val ranges = runCatching { m.carrierFrequencies }.getOrNull()
        if (ranges.isNullOrEmpty()) return hz
        if (ranges.any { hz in it.minFrequency..it.maxFrequency }) return hz
        return ranges.flatMap { listOf(it.minFrequency, it.maxFrequency) }.minBy { kotlin.math.abs(it - hz) }
    }

    fun buzz(long: Boolean = false) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = if (Build.VERSION.SDK_INT >= 29) {
            VibrationEffect.createPredefined(if (long) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK)
        } else {
            VibrationEffect.createOneShot(if (long) 30 else 12, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        runCatching { v.vibrate(effect) }
    }
}
