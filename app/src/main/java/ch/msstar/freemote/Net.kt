package ch.msstar.freemote

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** Steuerung über WLAN statt IR: welche Sprache der Fernseher spricht. */
enum class NetProto(val id: String, val label: String, val experimental: Boolean = false) {
    SAMSUNG("samsung", "Samsung (Tizen)"),
    LG("lg", "LG webOS", experimental = true),
    SONY("sony", "Sony Bravia", experimental = true),
    PHILIPS("philips", "Philips (JointSpace)", experimental = true),
    PANASONIC("panasonic", "Panasonic Viera", experimental = true),
    ROKU("roku", "Roku TV", experimental = true),
    ANDROIDTV("androidtv", "Android TV / Google TV", experimental = true);

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

/** Verbindung zu einem Fernseher: [secret] = Token/Schlüssel nach dem Koppeln, [mac] = fürs Einschalten (Wake-on-LAN). */
data class NetLink(val proto: NetProto, val host: String, val secret: String = "", val mac: String = "")

/** Ein im Netz gefundener Fernseher. */
data class NetCandidate(val proto: NetProto, val host: String, val name: String, val mac: String = "")

class NetException(message: String) : Exception(message)

/** Ein Fernseher-Protokoll. Zustand (offene Verbindung) steckt im Treiber; [send] verbindet bei Bedarf neu. */
abstract class TvDriver(var link: NetLink) : AutoCloseable {
    /** Wird mit einem neuen Token/Schlüssel aufgerufen, damit er gespeichert wird. */
    var onSecret: (String) -> Unit = {}
    protected fun newSecret(s: String) { link = link.copy(secret = s); onSecret(s) }

    abstract fun supports(key: Key): Boolean
    /** Verbindet und koppelt bei Bedarf. Wirft [NetException] mit einer lesbaren Meldung. */
    abstract suspend fun connect(pairing: Boolean = false)
    /** Sendet eine Taste. false = Fernseher nicht erreichbar. */
    abstract suspend fun send(key: Key): Boolean
    override fun close() {}

    /** Einschalten aus dem Standby: Wake-on-LAN, falls die MAC bekannt ist. */
    protected fun wakeOnLan(): Boolean = link.mac.isNotEmpty() && Lan.wake(link.mac)
}

object NetDrivers {
    fun create(link: NetLink): TvDriver = when (link.proto) {
        NetProto.SAMSUNG -> SamsungDriver(link)
        NetProto.LG -> LgDriver(link)
        NetProto.SONY -> SonyDriver(link)
        NetProto.PHILIPS -> PhilipsDriver(link)
        NetProto.PANASONIC -> PanasonicDriver(link)
        NetProto.ROKU -> RokuDriver(link)
        NetProto.ANDROIDTV -> AndroidTvDriver(link)
    }
}

/** Erste Nachricht, für die [f] etwas liefert. null = Zeitlimit oder Verbindung weg. */
suspend fun <T : Any> WsClient.await(timeoutMs: Long, f: (String) -> T?): T? =
    withTimeoutOrNull(timeoutMs) {
        for (m in messages) f(m)?.let { return@withTimeoutOrNull it }
        null
    }

private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

// ---------------------------------------------------------------------------------------------------------------
// Samsung Tizen (Modelle ab 2016): WebSocket auf Port 8002, beim ersten Mal fragt der Fernseher auf dem Bildschirm.
// ---------------------------------------------------------------------------------------------------------------
class SamsungDriver(link: NetLink) : TvDriver(link) {
    private var ws: WsClient? = null
    private val lock = Mutex()

    override fun supports(key: Key) = key in KEYS || key in APPS

    override suspend fun connect(pairing: Boolean) { lock.withLock { open(if (pairing) 45_000 else 6_000) } }

    private suspend fun open(waitMs: Long) {
        if (ws?.open == true) return
        ws?.close(); ws = null
        val name = Base64.getEncoder().encodeToString("Freemote".toByteArray())
        val token = if (link.secret.isNotEmpty()) "&token=${link.secret}" else ""
        val path = "/api/v2/channels/samsung.remote.control?name=$name"
        val client = try {
            WsClient.connect("wss://${link.host}:8002$path$token")
        } catch (e: Exception) {
            try { WsClient.connect("ws://${link.host}:8001$path") }
            catch (e2: Exception) { throw NetException("unreachable") }
        }
        val res = client.await(waitMs) { m ->
            val j = runCatching { JSONObject(m) }.getOrNull() ?: return@await null
            when (j.optString("event")) {
                "ms.channel.connect" -> j.optJSONObject("data")?.optString("token").orEmpty()
                "ms.channel.unauthorized", "ms.channel.timeOut" -> "!"
                else -> null
            }
        }
        if (res == null || res == "!") { client.close(); throw NetException(if (res == null) "timeout" else "denied") }
        if (res.isNotEmpty() && res != link.secret) newSecret(res)
        ws = client
    }

    override suspend fun send(key: Key): Boolean {
        for (attempt in 0..1) {
            try {
                lock.withLock {
                    open(6_000)
                    val json = if (key in APPS) {
                        """{"method":"ms.channel.emit","params":{"event":"ed.apps.launch","to":"host","data":{"action_type":"DEEP_LINK","appId":"${APPS.getValue(key)}"}}}"""
                    } else {
                        """{"method":"ms.remote.control","params":{"Cmd":"Click","DataOfCmd":"${KEYS.getValue(key)}","Option":"false","TypeOfRemote":"SendRemoteKey"}}"""
                    }
                    if (ws?.send(json) != true) { ws = null; throw NetException("lost") }
                }
                return true
            } catch (e: NetException) {
                if (attempt == 1 || e.message == "denied") break
            }
        }
        return key == Key.POWER && wakeOnLan()
    }

    override fun close() { ws?.close(); ws = null }

    companion object {
        val KEYS = mapOf(
            Key.POWER to "KEY_POWER", Key.VOL_UP to "KEY_VOLUP", Key.VOL_DOWN to "KEY_VOLDOWN", Key.MUTE to "KEY_MUTE",
            Key.CH_UP to "KEY_CHUP", Key.CH_DOWN to "KEY_CHDOWN",
            Key.UP to "KEY_UP", Key.DOWN to "KEY_DOWN", Key.LEFT to "KEY_LEFT", Key.RIGHT to "KEY_RIGHT", Key.OK to "KEY_ENTER",
            Key.BACK to "KEY_RETURN", Key.EXIT to "KEY_EXIT", Key.HOME to "KEY_HOME", Key.MENU to "KEY_MENU", Key.TOOLS to "KEY_TOOLS",
            Key.INFO to "KEY_INFO", Key.GUIDE to "KEY_GUIDE", Key.SOURCE to "KEY_SOURCE", Key.LIST to "KEY_CH_LIST",
            Key.PRE_CH to "KEY_PRECH", Key.TEXT to "KEY_TTX_MIX", Key.SUBTITLE to "KEY_SUB_TITLE",
            Key.PLAY to "KEY_PLAY", Key.PAUSE to "KEY_PAUSE", Key.STOP to "KEY_STOP", Key.REW to "KEY_REWIND", Key.FF to "KEY_FF",
            Key.RED to "KEY_RED", Key.GREEN to "KEY_GREEN", Key.YELLOW to "KEY_YELLOW", Key.BLUE to "KEY_CYAN",
        ) + Key.digits.associateWith { "KEY_${it.digit}" }
        val APPS = mapOf(Key.NETFLIX to "11101200001", Key.YOUTUBE to "111299001912", Key.PRIME to "3201512006785")
    }
}

// ---------------------------------------------------------------------------------------------------------------
// LG webOS: WebSocket auf Port 3001 (neuer) oder 3000. Tasten gehen über einen zweiten "Pointer"-Kanal.
// ---------------------------------------------------------------------------------------------------------------
class LgDriver(link: NetLink) : TvDriver(link) {
    private var ws: WsClient? = null
    private var pointer: WsClient? = null
    private val lock = Mutex()
    private var seq = 0

    override fun supports(key: Key) = key in BUTTONS || key in APPS || key == Key.POWER

    override suspend fun connect(pairing: Boolean) { lock.withLock { open(if (pairing) 45_000 else 6_000) } }

    private suspend fun open(waitMs: Long) {
        if (ws?.open == true) return
        ws?.close(); ws = null; pointer?.close(); pointer = null
        val client = try { WsClient.connect("wss://${link.host}:3001") } catch (e: Exception) {
            try { WsClient.connect("ws://${link.host}:3000") } catch (e2: Exception) { throw NetException("unreachable") }
        }
        val reg = JSONObject()
            .put("type", "register").put("id", "register_0")
            .put("payload", JSONObject()
                .put("forcePairing", false).put("pairingType", "PROMPT")
                .apply { if (link.secret.isNotEmpty()) put("client-key", link.secret) }
                .put("manifest", JSONObject()
                    .put("manifestVersion", 1).put("appVersion", "1.1")
                    .put("permissions", JSONArray(PERMISSIONS))))
        client.send(reg.toString())
        val key = client.await(waitMs) { m ->
            val j = runCatching { JSONObject(m) }.getOrNull() ?: return@await null
            when (j.optString("type")) {
                "registered" -> j.optJSONObject("payload")?.optString("client-key").orEmpty().ifEmpty { "-" }
                "error" -> "!"
                else -> null
            }
        }
        if (key == null || key == "!") { client.close(); throw NetException(if (key == null) "timeout" else "denied") }
        if (key != "-" && key != link.secret) newSecret(key)
        ws = client
    }

    private suspend fun pointerSocket(): WsClient? {
        pointer?.takeIf { it.open }?.let { return it }
        val c = ws ?: return null
        c.send("""{"type":"request","id":"ptr","uri":"ssap://com.webos.service.networkinput/getPointerInputSocket"}""")
        val path = c.await(4_000) { m ->
            val j = runCatching { JSONObject(m) }.getOrNull() ?: return@await null
            if (j.optString("id") == "ptr") j.optJSONObject("payload")?.optString("socketPath").orEmpty().ifEmpty { "!" } else null
        }
        if (path == null || path == "!") return null
        return runCatching { WsClient.connect(path) }.getOrNull()?.also { pointer = it }
    }

    private fun request(uri: String, payload: JSONObject? = null): Boolean {
        val j = JSONObject().put("type", "request").put("id", "r${seq++}").put("uri", uri)
        if (payload != null) j.put("payload", payload)
        return ws?.send(j.toString()) == true
    }

    override suspend fun send(key: Key): Boolean {
        for (attempt in 0..1) {
            try {
                lock.withLock {
                    open(6_000)
                    val ok = when {
                        key == Key.POWER -> request("ssap://system/turnOff")
                        key in APPS -> request("ssap://system.launcher/launch", JSONObject().put("id", APPS.getValue(key)))
                        else -> pointerSocket()?.send("type:button\nname:${BUTTONS.getValue(key)}\n\n") == true
                    }
                    if (!ok) { ws?.close(); ws = null; throw NetException("lost") }
                }
                return true
            } catch (e: NetException) {
                if (attempt == 1 || e.message == "denied") break
            }
        }
        return key == Key.POWER && wakeOnLan()
    }

    override fun close() { ws?.close(); pointer?.close(); ws = null; pointer = null }

    companion object {
        val BUTTONS = mapOf(
            Key.VOL_UP to "VOLUMEUP", Key.VOL_DOWN to "VOLUMEDOWN", Key.MUTE to "MUTE", Key.CH_UP to "CHANNELUP", Key.CH_DOWN to "CHANNELDOWN",
            Key.UP to "UP", Key.DOWN to "DOWN", Key.LEFT to "LEFT", Key.RIGHT to "RIGHT", Key.OK to "ENTER",
            Key.BACK to "BACK", Key.EXIT to "EXIT", Key.HOME to "HOME", Key.MENU to "MENU", Key.INFO to "INFO", Key.LIST to "LIST",
            Key.PLAY to "PLAY", Key.PAUSE to "PAUSE", Key.STOP to "STOP", Key.REW to "REWIND", Key.FF to "FASTFORWARD",
            Key.RED to "RED", Key.GREEN to "GREEN", Key.YELLOW to "YELLOW", Key.BLUE to "BLUE",
        ) + Key.digits.associateWith { it.digit!! }
        val APPS = mapOf(Key.NETFLIX to "netflix", Key.YOUTUBE to "youtube.leanback.v4", Key.PRIME to "amazon")
        private val PERMISSIONS = listOf(
            "LAUNCH", "LAUNCH_WEBAPP", "CONTROL_AUDIO", "CONTROL_POWER", "CONTROL_INPUT_TV", "CONTROL_INPUT_TEXT",
            "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Sony Bravia: IRCC über HTTP. Der Fernseher verlangt einen "Pre-Shared Key" (in den Netzwerkeinstellungen selbst gesetzt).
// ---------------------------------------------------------------------------------------------------------------
class SonyDriver(link: NetLink) : TvDriver(link) {
    private var codes: Map<String, String>? = null
    private val base get() = "http://${link.host}"
    private val auth get() = mapOf("X-Auth-PSK" to link.secret)

    override fun supports(key: Key) = key == Key.POWER || key in NAMES && (codes?.let { c -> NAMES.getValue(key).any { it in c } } ?: true)

    private fun rpc(method: String, params: String = ""): JSONObject {
        val r = Lan.http("POST", "$base/sony/system",
            """{"method":"$method","id":1,"params":[$params],"version":"1.0"}""",
            auth + ("Content-Type" to "application/json"))
        if (r.code == 403) throw NetException("denied")
        if (r.code != 200) throw NetException("unreachable")
        return JSONObject(r.body)
    }

    override suspend fun connect(pairing: Boolean) = io {
        val list = try { rpc("getRemoteControllerInfo").optJSONArray("result")?.optJSONArray(1) } catch (e: NetException) { throw e }
            catch (e: Exception) { throw NetException("unreachable") }
        val map = HashMap<String, String>()
        for (i in 0 until (list?.length() ?: 0)) list?.optJSONObject(i)?.let { map[it.optString("name")] = it.optString("value") }
        if (map.isEmpty()) throw NetException("denied")
        codes = map
        Unit
    }

    private fun ircc(code: String): Boolean {
        val body = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1"><IRCCCode>$code</IRCCCode></u:X_SendIRCC></s:Body></s:Envelope>"""
        return Lan.http("POST", "$base/sony/IRCC", body, auth + mapOf(
            "Content-Type" to "text/xml; charset=UTF-8",
            "SOAPACTION" to "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")).code == 200
    }

    override suspend fun send(key: Key): Boolean {
        if (codes == null) {
            try { connect() } catch (e: NetException) { return key == Key.POWER && wakeOnLan() }
        }
        return sendKey(key)
    }

    private suspend fun sendKey(key: Key): Boolean = io {
        try {
            val c = codes ?: return@io false
            if (key == Key.POWER) {
                val status = runCatching { rpc("getPowerStatus").optJSONArray("result")?.optJSONObject(0)?.optString("status") }.getOrNull()
                if (status == "standby") { rpc("setPowerStatus", """{"status":true}"""); return@io true }
                val code = c["PowerOff"] ?: c["TvPower"] ?: c["Power"] ?: return@io false
                return@io ircc(code)
            }
            val code = NAMES[key]?.firstNotNullOfOrNull { c[it] } ?: return@io false
            ircc(code)
        } catch (e: Exception) {
            if (key == Key.POWER) wakeOnLan() else false
        }
    }

    companion object {
        val NAMES: Map<Key, List<String>> = mapOf(
            Key.VOL_UP to listOf("VolumeUp"), Key.VOL_DOWN to listOf("VolumeDown"), Key.MUTE to listOf("Mute"),
            Key.CH_UP to listOf("ChannelUp"), Key.CH_DOWN to listOf("ChannelDown"),
            Key.UP to listOf("Up"), Key.DOWN to listOf("Down"), Key.LEFT to listOf("Left"), Key.RIGHT to listOf("Right"),
            Key.OK to listOf("Confirm"), Key.BACK to listOf("Return"), Key.EXIT to listOf("Exit"), Key.HOME to listOf("Home"),
            Key.MENU to listOf("Options", "TopMenu"), Key.TOOLS to listOf("ActionMenu"), Key.INFO to listOf("Display"),
            Key.GUIDE to listOf("EPG", "GGuide"), Key.SOURCE to listOf("Input"), Key.PRE_CH to listOf("Jump"),
            Key.TEXT to listOf("Teletext"), Key.SUBTITLE to listOf("SubTitle", "ClosedCaption"),
            Key.PLAY to listOf("Play"), Key.PAUSE to listOf("Pause"), Key.STOP to listOf("Stop"),
            Key.REW to listOf("Rewind"), Key.FF to listOf("Forward"),
            Key.RED to listOf("Red"), Key.GREEN to listOf("Green"), Key.YELLOW to listOf("Yellow"), Key.BLUE to listOf("Blue"),
            Key.NETFLIX to listOf("Netflix", "NetflixButton"),
        ) + Key.digits.associateWith { listOf("Num${it.digit}") }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Philips (ältere/nicht-Android-Modelle mit JointSpace, API 6, ohne Anmeldung)
// ---------------------------------------------------------------------------------------------------------------
class PhilipsDriver(link: NetLink) : TvDriver(link) {
    override fun supports(key: Key) = key in KEYS

    override suspend fun connect(pairing: Boolean) = io {
        val ok = runCatching { Lan.http("GET", "http://${link.host}:1925/6/system").code == 200 }.getOrDefault(false)
        if (!ok) throw NetException("unreachable")
    }

    override suspend fun send(key: Key): Boolean = io {
        val k = KEYS[key] ?: return@io false
        runCatching { Lan.http("POST", "http://${link.host}:1925/6/input/key", """{"key":"$k"}""", mapOf("Content-Type" to "application/json")).code == 200 }
            .getOrDefault(false)
    }

    companion object {
        val KEYS = mapOf(
            Key.POWER to "Standby", Key.VOL_UP to "VolumeUp", Key.VOL_DOWN to "VolumeDown", Key.MUTE to "Mute",
            Key.CH_UP to "ChannelStepUp", Key.CH_DOWN to "ChannelStepDown",
            Key.UP to "CursorUp", Key.DOWN to "CursorDown", Key.LEFT to "CursorLeft", Key.RIGHT to "CursorRight", Key.OK to "Confirm",
            Key.BACK to "Back", Key.HOME to "Home", Key.MENU to "Options", Key.INFO to "Info", Key.GUIDE to "Find", Key.SOURCE to "Source",
            Key.TEXT to "Teletext", Key.SUBTITLE to "Subtitle", Key.EXIT to "Back",
            Key.PLAY to "Play", Key.PAUSE to "Pause", Key.STOP to "Stop", Key.REW to "Rewind", Key.FF to "FastForward",
            Key.RED to "RedColour", Key.GREEN to "GreenColour", Key.YELLOW to "YellowColour", Key.BLUE to "BlueColour",
        ) + Key.digits.associateWith { "Digit${it.digit}" }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Panasonic Viera (unverschlüsseltes NRC auf Port 55000; neuere Modelle verlangen Verschlüsselung und gehen so nicht)
// ---------------------------------------------------------------------------------------------------------------
class PanasonicDriver(link: NetLink) : TvDriver(link) {
    override fun supports(key: Key) = key in KEYS

    override suspend fun connect(pairing: Boolean) = io {
        if (!Lan.portOpen(link.host, 55000, 2000)) throw NetException("unreachable")
    }

    override suspend fun send(key: Key): Boolean = io {
        val k = KEYS[key] ?: return@io false
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:X_SendKey xmlns:u="urn:panasonic-com:service:p00NetworkControl:1"><X_KeyEvent>$k</X_KeyEvent></u:X_SendKey></s:Body></s:Envelope>"""
        runCatching {
            Lan.http("POST", "http://${link.host}:55000/nrc/control_0/", body, mapOf(
                "Content-Type" to "text/xml; charset=\"utf-8\"",
                "SOAPACTION" to "\"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey\"")).code == 200
        }.getOrDefault(false)
    }

    companion object {
        val KEYS = mapOf(
            Key.POWER to "NRC_POWER-ONOFF", Key.VOL_UP to "NRC_VOLUP-ONOFF", Key.VOL_DOWN to "NRC_VOLDOWN-ONOFF", Key.MUTE to "NRC_MUTE-ONOFF",
            Key.CH_UP to "NRC_CH_UP-ONOFF", Key.CH_DOWN to "NRC_CH_DOWN-ONOFF",
            Key.UP to "NRC_UP-ONOFF", Key.DOWN to "NRC_DOWN-ONOFF", Key.LEFT to "NRC_LEFT-ONOFF", Key.RIGHT to "NRC_RIGHT-ONOFF",
            Key.OK to "NRC_ENTER-ONOFF", Key.BACK to "NRC_RETURN-ONOFF", Key.EXIT to "NRC_CANCEL-ONOFF", Key.HOME to "NRC_HOME-ONOFF",
            Key.MENU to "NRC_MENU-ONOFF", Key.INFO to "NRC_INFO-ONOFF", Key.GUIDE to "NRC_GUIDE-ONOFF", Key.SOURCE to "NRC_CHG_INPUT-ONOFF",
            Key.TEXT to "NRC_TEXT-ONOFF", Key.SUBTITLE to "NRC_STTL-ONOFF", Key.TOOLS to "NRC_SUBMENU-ONOFF",
            Key.PLAY to "NRC_PLAY-ONOFF", Key.PAUSE to "NRC_PAUSE-ONOFF", Key.STOP to "NRC_STOP-ONOFF", Key.REW to "NRC_REW-ONOFF", Key.FF to "NRC_FF-ONOFF",
            Key.RED to "NRC_RED-ONOFF", Key.GREEN to "NRC_GREEN-ONOFF", Key.YELLOW to "NRC_YELLOW-ONOFF", Key.BLUE to "NRC_BLUE-ONOFF",
            Key.NETFLIX to "NRC_NETFLIX-ONOFF",
        ) + Key.digits.associateWith { "NRC_D${it.digit}-ONOFF" }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Roku TV (z. B. TCL mit Roku): External Control Protocol auf Port 8060
// ---------------------------------------------------------------------------------------------------------------
class RokuDriver(link: NetLink) : TvDriver(link) {
    override fun supports(key: Key) = key in KEYS || key in APPS

    override suspend fun connect(pairing: Boolean) = io {
        val ok = runCatching { Lan.http("GET", "http://${link.host}:8060/query/device-info").code == 200 }.getOrDefault(false)
        if (!ok) throw NetException("unreachable")
    }

    override suspend fun send(key: Key): Boolean = io {
        val url = APPS[key]?.let { "http://${link.host}:8060/launch/$it" }
            ?: KEYS[key]?.let { "http://${link.host}:8060/keypress/$it" } ?: return@io false
        val ok = runCatching { Lan.http("POST", url).code in 200..299 }.getOrDefault(false)
        if (!ok && key == Key.POWER) wakeOnLan() else ok
    }

    companion object {
        val KEYS = mapOf(
            Key.POWER to "Power", Key.VOL_UP to "VolumeUp", Key.VOL_DOWN to "VolumeDown", Key.MUTE to "VolumeMute",
            Key.CH_UP to "ChannelUp", Key.CH_DOWN to "ChannelDown",
            Key.UP to "Up", Key.DOWN to "Down", Key.LEFT to "Left", Key.RIGHT to "Right", Key.OK to "Select",
            Key.BACK to "Back", Key.HOME to "Home", Key.EXIT to "Home", Key.MENU to "Info", Key.INFO to "Info",
            Key.PLAY_PAUSE to "Play", Key.PLAY to "Play", Key.PAUSE to "Play", Key.REW to "Rev", Key.FF to "Fwd",
            Key.SOURCE to "InputTuner",
        ) + Key.digits.associateWith { "Lit_${it.digit}" }
        val APPS = mapOf(Key.NETFLIX to "12", Key.YOUTUBE to "837", Key.PRIME to "13")
    }
}

const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

/** Ab Android 17 braucht jede App eine Erlaubnis für Geräte im Heimnetz. Davor gibt es sie nicht (= immer erlaubt). */
fun localNetworkGranted(context: android.content.Context): Boolean =
    android.os.Build.VERSION.SDK_INT < 37 ||
        context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
