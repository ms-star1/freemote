package ch.msstar.freemote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder

/** Sucht Fernseher im eigenen Heimnetz (Port-Suche im /24-Netz) und erkennt ihr Protokoll. */
object NetScan {
    private const val SAMSUNG_REST = 8001
    private const val SAMSUNG_WSS = 8002
    private val PORTS = intArrayOf(8001, 8002, 3000, 3001, 1925, 55000, 8060, 6466, 80)

    /** Eigene IPv4 im WLAN, z. B. "192.168.0.23" (ohne Mobilfunk). */
    fun localAddress(): Pair<String, Int>? = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") }
            .flatMap { it.interfaceAddresses.asSequence() }
            .firstOrNull { val a = it.address; a is Inet4Address && a.isSiteLocalAddress }
            ?.let { it.address.hostAddress!! to it.networkPrefixLength.toInt() }
    }.getOrNull()

    /** Alle Adressen im selben /24 (grössere Netze werden auf das eigene /24 begrenzt). */
    fun hostsOf(ip: String): List<String> {
        val p = ip.split('.')
        if (p.size != 4) return emptyList()
        val base = p.take(3).joinToString(".")
        return (1..254).map { "$base.$it" }.filter { it != ip }
    }

    /** Durchsucht das Netz. [onFound] wird für jeden erkannten Fernseher sofort aufgerufen, [onProgress] mit 0..1. */
    suspend fun scan(onProgress: (Float) -> Unit, onFound: (NetCandidate) -> Unit) = withContext(Dispatchers.IO) {
        val (ip, _) = localAddress() ?: return@withContext
        val hosts = hostsOf(ip)
        val gate = Semaphore(64)
        var done = 0
        coroutineScope {
            hosts.map { h ->
                async {
                    gate.withPermit {
                        val open = PORTS.filter { Lan.portOpen(h, it, 350) }
                        if (open.isNotEmpty()) identify(h, open).forEach(onFound)
                    }
                    onProgress(++done / hosts.size.toFloat())
                }
            }.awaitAll()
        }
    }

    /** Prüft einen einzelnen Rechner (auch bei manueller IP). */
    suspend fun probe(host: String): List<NetCandidate> = withContext(Dispatchers.IO) {
        identify(host, PORTS.filter { Lan.portOpen(host, it, 1200) })
    }

    private suspend fun identify(host: String, open: List<Int>): List<NetCandidate> {
        val out = ArrayList<NetCandidate>()
        fun add(p: NetProto, name: String, mac: String = "") { out += NetCandidate(p, host, name, mac) }

        if (SAMSUNG_WSS in open || SAMSUNG_REST in open) {
            val r = runCatching { Lan.http("GET", "http://$host:$SAMSUNG_REST/api/v2/", timeoutMs = 1500) }.getOrNull()
            val dev = if (r?.code == 200) runCatching { JSONObject(r.body).optJSONObject("device") }.getOrNull() else null
            if (dev != null) {
                val name = dev.optString("name").ifEmpty { dev.optString("modelName") }
                    .let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                add(NetProto.SAMSUNG, name.ifEmpty { "Samsung TV" }, dev.optString("wifiMac"))
            } else if (SAMSUNG_WSS in open) add(NetProto.SAMSUNG, "Samsung TV")
        }
        if (3001 in open || 3000 in open) {
            val ok = runCatching {
                val ws = try { WsClient.connect("wss://$host:3001", timeoutMs = 1500) } catch (e: Exception) { WsClient.connect("ws://$host:3000", timeoutMs = 1500) }
                ws.close(); true
            }.getOrDefault(false)
            if (ok) add(NetProto.LG, "LG webOS TV")
        }
        if (8060 in open) {
            runCatching { Lan.http("GET", "http://$host:8060/query/device-info", timeoutMs = 1500) }.getOrNull()
                ?.takeIf { it.code == 200 && it.body.contains("<device-info") }?.let { r ->
                    fun tag(t: String) = Regex("<$t>([^<]*)</$t>").find(r.body)?.groupValues?.get(1).orEmpty()
                    val name = tag("user-device-name").ifEmpty { tag("friendly-device-name") }.ifEmpty { "Roku TV" }
                    val mac = tag("ethernet-mac").ifEmpty { tag("wifi-mac") }.uppercase()
                    add(NetProto.ROKU, name, mac)
                }
        }
        if (1925 in open) {
            runCatching { Lan.http("GET", "http://$host:1925/6/system", timeoutMs = 1500) }.getOrNull()
                ?.takeIf { it.code == 200 }?.let { r ->
                    add(NetProto.PHILIPS, runCatching { JSONObject(r.body).optString("name") }.getOrNull().orEmpty().ifEmpty { "Philips TV" })
                }
        }
        if (55000 in open) add(NetProto.PANASONIC, "Panasonic TV")
        if (80 in open) {
            runCatching {
                Lan.http("POST", "http://$host/sony/system", """{"method":"getInterfaceInformation","id":1,"params":[],"version":"1.0"}""",
                    mapOf("Content-Type" to "application/json"), 1500)
            }.getOrNull()?.takeIf { it.code == 200 && it.body.contains("productName") }?.let { r ->
                val res = runCatching { JSONObject(r.body).optJSONArray("result")?.optJSONObject(0) }.getOrNull()
                add(NetProto.SONY, res?.optString("modelName").orEmpty().ifEmpty { "Sony Bravia" })
            }
        }
        if (6466 in open) add(NetProto.ANDROIDTV, "Android TV")
        return out
    }

    /** Welche Protokolle passen zur gewählten Marke (zum Vorsortieren der Liste). */
    fun likely(brandId: String): List<NetProto> = when (brandId) {
        "samsung" -> listOf(NetProto.SAMSUNG)
        "lg" -> listOf(NetProto.LG)
        "sony" -> listOf(NetProto.SONY, NetProto.ANDROIDTV)
        "philips" -> listOf(NetProto.PHILIPS, NetProto.ANDROIDTV)
        "panasonic" -> listOf(NetProto.PANASONIC, NetProto.ANDROIDTV)
        "tcl" -> listOf(NetProto.ROKU, NetProto.ANDROIDTV)
        else -> listOf(NetProto.ANDROIDTV)
    }
}
