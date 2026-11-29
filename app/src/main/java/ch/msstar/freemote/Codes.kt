package ch.msstar.freemote

/** Alle Tasten der Fernbedienung. [repeat] = wiederholt sich beim Gedrückthalten. */
enum class Key(val label: String, val repeat: Boolean = false) {
    POWER("Ein/Aus"), VOL_UP("Lauter", true), VOL_DOWN("Leiser", true), MUTE("Stumm"),
    CH_UP("Kanal +", true), CH_DOWN("Kanal −", true),
    UP("Hoch", true), DOWN("Runter", true), LEFT("Links", true), RIGHT("Rechts", true), OK("OK"),
    BACK("Zurück"), EXIT("Beenden"), HOME("Home"), MENU("Menü"), TOOLS("Optionen"), INFO("Info"),
    GUIDE("TV-Guide"), SOURCE("Quelle"), LIST("Senderliste"), PRE_CH("Vorheriger"), TEXT("Teletext"),
    SUBTITLE("Untertitel"), PLAY("Play"), PAUSE("Pause"), PLAY_PAUSE("Play/Pause"), STOP("Stopp"),
    REW("Zurückspulen", true), FF("Vorspulen", true),
    RED("Rot"), GREEN("Grün"), YELLOW("Gelb"), BLUE("Blau"),
    NETFLIX("Netflix"), YOUTUBE("YouTube"), PRIME("Prime Video"),
    D0("0"), D1("1"), D2("2"), D3("3"), D4("4"), D5("5"), D6("6"), D7("7"), D8("8"), D9("9");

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
