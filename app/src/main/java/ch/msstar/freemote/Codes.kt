package ch.msstar.freemote

import androidx.annotation.StringRes

/** Alle Tasten der Fernbedienung. [repeat] = wiederholt sich beim Gedrückthalten. */
enum class Key(@StringRes val label: Int, val repeat: Boolean = false, val digit: String? = null) {
    POWER(R.string.key_power), VOL_UP(R.string.key_vol_up, true), VOL_DOWN(R.string.key_vol_down, true), MUTE(R.string.key_mute),
    CH_UP(R.string.key_ch_up, true), CH_DOWN(R.string.key_ch_down, true),
    UP(R.string.key_up, true), DOWN(R.string.key_down, true), LEFT(R.string.key_left, true), RIGHT(R.string.key_right, true), OK(R.string.key_ok),
    BACK(R.string.key_back), EXIT(R.string.key_exit), HOME(R.string.key_home), MENU(R.string.key_menu), TOOLS(R.string.key_tools), INFO(R.string.key_info),
    GUIDE(R.string.key_guide), SOURCE(R.string.key_source), LIST(R.string.key_list), PRE_CH(R.string.key_pre_ch), TEXT(R.string.key_text),
    SUBTITLE(R.string.key_subtitle), PLAY(R.string.key_play), PAUSE(R.string.key_pause), PLAY_PAUSE(R.string.key_play_pause), STOP(R.string.key_stop),
    REW(R.string.key_rew, true), FF(R.string.key_ff, true),
    RED(R.string.key_red), GREEN(R.string.key_green), YELLOW(R.string.key_yellow), BLUE(R.string.key_blue),
    NETFLIX(R.string.key_netflix), YOUTUBE(R.string.key_youtube), PRIME(R.string.key_prime),
    D0(0, digit = "0"), D1(0, digit = "1"), D2(0, digit = "2"), D3(0, digit = "3"), D4(0, digit = "4"),
    D5(0, digit = "5"), D6(0, digit = "6"), D7(0, digit = "7"), D8(0, digit = "8"), D9(0, digit = "9");

    companion object {
        val digits = listOf(D1, D2, D3, D4, D5, D6, D7, D8, D9, D0)
        private val byName = entries.associateBy { it.name }
        fun of(name: String) = byName[name]
    }
}

class CodeSet(
    val id: String,
    val brand: Brand,
    val number: Int,
    val remoteCount: Int,
    val models: List<String>,
    val keys: Map<Key, Signal>,
) {
    fun has(key: Key) = key in keys
    /** Taste mit Ersatz: Fehlt Play oder Pause, kann Play/Pause einspringen (und umgekehrt). */
    fun signal(key: Key): Signal? = keys[key] ?: when (key) {
        Key.PLAY, Key.PAUSE -> keys[Key.PLAY_PAUSE]
        Key.PLAY_PAUSE -> keys[Key.PLAY]
        Key.HOME -> keys[Key.MENU]
        Key.EXIT -> keys[Key.BACK]
        else -> null
    }
}

class Brand(val id: String, val name: String) {
    val sets = ArrayList<CodeSet>()
}

/** Liest assets/codes.txt (erzeugt von tools/gen_codes.py). */
object CodeDb {
    fun parse(text: String): List<Brand> {
        val brands = ArrayList<Brand>()
        var brand: Brand? = null
        var keys: MutableMap<Key, Signal>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val f = line.split(' ')
            when (f[0]) {
                "B" -> brand = Brand(f[1], f.drop(2).joinToString(" ")).also { brands += it }
                "S" -> {
                    val b = brand ?: continue
                    val k = LinkedHashMap<Key, Signal>().also { keys = it }
                    val models = f.getOrNull(3)?.takeIf { it != "-" }
                        ?.split(',')?.map { it.replace('_', ' ') }.orEmpty()
                    b.sets += CodeSet(f[1], b, b.sets.size + 1, f[2].toInt(), models, k)
                }
                "K" -> {
                    val key = Key.of(f[1]) ?: continue
                    val sig = if (f[2] == "RAW") {
                        Signal.Raw(f[3].toInt(), IntArray(f.size - 4) { f[it + 4].toInt() })
                    } else {
                        val p = runCatching { Protocol.valueOf(f[2]) }.getOrNull() ?: continue
                        Signal.Parsed(p, f[3].toLong(), f[4].toLong())
                    }
                    keys?.put(key, sig)
                }
            }
        }
        return brands
    }
}
