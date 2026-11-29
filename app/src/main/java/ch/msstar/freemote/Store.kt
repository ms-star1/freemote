package ch.msstar.freemote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.UUID

data class Device(val id: String, val name: String, val setId: String)

/** Geräte und Einstellungen, gespeichert in SharedPreferences. */
class Store(context: Context, val brands: List<Brand>) {
    private val prefs = context.getSharedPreferences("freemote", Context.MODE_PRIVATE)
    private val sets = brands.flatMap { it.sets }.associateBy { it.id }

    val devices = mutableStateListOf<Device>()
    var currentId by mutableStateOf<String?>(null); private set
    var vibrate by mutableStateOf(prefs.getBoolean("vibrate", true)); private set
    var holdRepeat by mutableStateOf(prefs.getBoolean("holdRepeat", true)); private set
    var tab by mutableIntStateOf(prefs.getInt("tab", 0)); private set

    init {
        prefs.getString("devices", "").orEmpty().lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val f = line.split('\t')
            if (f.size == 3 && f[2] in sets) devices += Device(f[0], f[1], f[2])
        }
        currentId = prefs.getString("current", null)?.takeIf { id -> devices.any { it.id == id } }
            ?: devices.firstOrNull()?.id
    }

    val current: Device? get() = devices.firstOrNull { it.id == currentId }
    fun setOf(d: Device): CodeSet = sets.getValue(d.setId)
    fun set(id: String): CodeSet? = sets[id]

    fun select(id: String) { currentId = id; save() }

    fun add(name: String, setId: String): Device {
        val d = Device(UUID.randomUUID().toString(), clean(name), setId)
        devices += d
        currentId = d.id
        save()
        return d
    }

    fun update(id: String, name: String? = null, setId: String? = null) {
        val i = devices.indexOfFirst { it.id == id }
        if (i < 0) return
        devices[i] = devices[i].copy(name = name?.let(::clean) ?: devices[i].name, setId = setId ?: devices[i].setId)
        save()
    }

    fun delete(id: String) {
        devices.removeAll { it.id == id }
        if (currentId == id) currentId = devices.firstOrNull()?.id
        save()
    }

    /** Vorschlag "Samsung TV", bei Doppel "Samsung TV 2" usw. */
    fun suggestName(brand: Brand): String {
        val base = "${brand.name} TV"
        if (devices.none { it.name == base }) return base
        var n = 2
        while (devices.any { it.name == "$base $n" }) n++
        return "$base $n"
    }

    fun updateVibrate(v: Boolean) { vibrate = v; prefs.edit { putBoolean("vibrate", v) } }
    fun updateHoldRepeat(v: Boolean) { holdRepeat = v; prefs.edit { putBoolean("holdRepeat", v) } }
    fun updateTab(v: Int) { tab = v; prefs.edit { putInt("tab", v) } }

    private fun clean(name: String) = name.replace(Regex("[\\t\\n\\r]"), " ").trim().take(40).ifEmpty { "TV" }

    private fun save() = prefs.edit {
        putString("devices", devices.joinToString("\n") { "${it.id}\t${it.name}\t${it.setId}" })
        putString("current", currentId)
    }
}
