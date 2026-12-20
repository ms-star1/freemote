package ch.msstar.freemote

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Wahl zwischen IR und WLAN. Ohne IR-Sender im Handy wird WLAN empfohlen. */
@Composable
fun ModeStep(hasIr: Boolean, onIr: () -> Unit, onWifi: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
        Text(stringResource(R.string.how_connect), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))
        ModeCard(Icons.Rounded.SettingsRemote, stringResource(R.string.mode_ir), stringResource(if (hasIr) R.string.mode_ir_sub else R.string.mode_ir_none), dim = !hasIr, onClick = onIr)
        Spacer(Modifier.height(12.dp))
        ModeCard(Icons.Rounded.Wifi, stringResource(R.string.mode_wifi), stringResource(R.string.mode_wifi_sub), badge = if (!hasIr) stringResource(R.string.recommended) else null, onClick = onWifi)
    }
}

@Composable
private fun ModeCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, dim: Boolean = false, badge: String? = null, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = C.panel,
        modifier = Modifier.fillMaxWidth().border(1.dp, C.outline, RoundedCornerShape(20.dp))) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (dim) C.muted else C.accent, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (badge != null) { Spacer(Modifier.width(8.dp)); Text(badge, style = MaterialTheme.typography.labelMedium, color = C.green) }
                }
                Spacer(Modifier.height(2.dp))
                Text(sub, style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
        }
    }
}

/** Fernseher im WLAN suchen oder die IP von Hand eingeben. */
@Composable
fun NetScanStep(brand: Brand, onPick: (NetCandidate) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(localNetworkGranted(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) launcher.launch(LOCAL_NETWORK_PERMISSION) }

    val found = remember { mutableStateListOf<NetCandidate>() }
    var progress by remember { mutableFloatStateOf(0f) }
    var scanning by remember { mutableStateOf(false) }
    var round by remember { mutableStateOf(0) }
    var manual by remember { mutableStateOf("") }
    var manualBusy by remember { mutableStateOf(false) }
    var manualMiss by remember { mutableStateOf(false) }
    val noWifi = remember(round) { NetScan.localAddress() == null }

    LaunchedEffect(allowed, round) {
        if (!allowed) return@LaunchedEffect
        found.clear(); progress = 0f; scanning = true
        NetScan.scan({ progress = it }, { c -> if (found.none { it.host == c.host && it.proto == c.proto }) found += c })
        scanning = false
    }
    val likely = NetScan.likely(brand.id)
    val sorted = found.sortedWith(compareBy({ if (it.proto in likely) 0 else 1 }, { it.host.substringAfterLast('.').toIntOrNull() ?: 0 }))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
        Text(stringResource(R.string.net_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.net_text), style = MaterialTheme.typography.bodyMedium, color = C.muted)
        Spacer(Modifier.height(16.dp))
        when {
            !allowed -> {
                Text(stringResource(R.string.local_net_needed), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { launcher.launch(LOCAL_NETWORK_PERMISSION) }) { Text(stringResource(R.string.allow)) }
            }
            noWifi -> Text(stringResource(R.string.no_wifi), style = MaterialTheme.typography.bodyMedium, color = C.yellow)
            scanning -> {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp), color = C.accent, trackColor = C.key, drawStopIndicator = {})
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.searching), style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        sorted.forEach { c ->
            Surface(onClick = { onPick(c) }, shape = RoundedCornerShape(18.dp), color = C.panel, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Tv, null, tint = if (c.proto in likely) C.accent else C.muted)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("${c.host} · ${c.proto.label}", style = MaterialTheme.typography.bodySmall, color = C.muted)
                    }
                }
            }
        }
        if (!scanning && allowed && !noWifi && sorted.isEmpty()) {
            Text(stringResource(R.string.none_found), style = MaterialTheme.typography.bodyMedium, color = C.muted)
        }
        if (!scanning && allowed) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { round++ }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.search_again))
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.enter_ip), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        val check = {
            val ip = manual.trim()
            if (ip.isNotEmpty() && !manualBusy) scope.launch {
                manualBusy = true; manualMiss = false
                val r = NetScan.probe(ip)
                manualBusy = false
                val pick = r.firstOrNull { it.proto in likely } ?: r.firstOrNull()
                if (pick != null) onPick(pick) else manualMiss = true
            }
        }
        OutlinedTextField(
            value = manual, onValueChange = { manual = it.take(45); manualMiss = false }, singleLine = true,
            label = { Text("192.168.0.20") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { check() }),
            supportingText = if (manualMiss) ({ Text(stringResource(R.string.ip_nothing)) }) else null,
            isError = manualMiss, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { check() }, enabled = manual.isNotBlank() && !manualBusy, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            if (manualBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = C.text) else Text(stringResource(R.string.check))
        }
        Spacer(Modifier.height(24.dp))
    }
}

private enum class PairState { Working, Waiting, NeedKey, NeedCode, Failed }

/** Verbinden und koppeln, je nach Protokoll mit Bestätigung am TV, Schlüssel (Sony) oder Code (Android TV). */
@Composable
fun NetPairStep(cand: NetCandidate, onBack: () -> Unit, onPaired: (NetLink) -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember(cand) { mutableStateOf(if (cand.proto == NetProto.SONY) PairState.NeedKey else PairState.Working) }
    var error by remember(cand) { mutableStateOf("") }
    var input by remember(cand) { mutableStateOf("") }
    var attempt by remember(cand) { mutableStateOf(0) }
    val driver = remember(cand, attempt) { NetDrivers.create(NetLink(cand.proto, cand.host, mac = cand.mac)) }
    val atv = remember(cand, attempt) { if (cand.proto == NetProto.ANDROIDTV) AtvPairing(cand.host) else null }
    DisposableEffect(driver) { onDispose { driver.close(); atv?.close() } }

    fun fail(e: Exception) {
        error = when ((e as? NetException)?.message) { "denied" -> "denied"; "timeout" -> "timeout"; else -> "unreachable" }
        state = PairState.Failed
    }
    suspend fun finish() {
        try { driver.connect(pairing = true); onPaired(driver.link) } catch (e: Exception) { fail(e) }
    }
    // Sony: nach Eingabe des Schlüssels; sonst gleich beim Öffnen
    LaunchedEffect(cand, attempt) {
        when (cand.proto) {
            NetProto.SONY -> {}
            NetProto.ANDROIDTV -> try { state = PairState.Working; atv!!.start(); state = PairState.NeedCode } catch (e: Exception) { fail(e) }
            NetProto.SAMSUNG, NetProto.LG -> { state = PairState.Waiting; finish() }
            else -> { state = PairState.Working; finish() }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Text("${cand.name}", style = MaterialTheme.typography.headlineMedium)
        Text("${cand.host} · ${cand.proto.label}", style = MaterialTheme.typography.bodyMedium, color = C.muted)
        if (cand.proto.experimental) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.experimental), style = MaterialTheme.typography.bodySmall, color = C.yellow)
        }
        Spacer(Modifier.height(24.dp))
        when (state) {
            PairState.Working -> { CircularProgressIndicator(color = C.accent); Spacer(Modifier.height(12.dp)); Text(stringResource(R.string.connecting), color = C.muted) }
            PairState.Waiting -> {
                CircularProgressIndicator(color = C.accent); Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.confirm_on_tv), style = MaterialTheme.typography.bodyLarge)
            }
            PairState.NeedKey -> {
                Text(stringResource(R.string.sony_key_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(input, { input = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.psk)) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Button(enabled = input.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), onClick = {
                    val d = NetDrivers.create(NetLink(cand.proto, cand.host, input.trim(), cand.mac))
                    state = PairState.Working
                    scope.launch { try { d.connect(pairing = true); onPaired(d.link) } catch (e: Exception) { fail(e) } }
                }) { Text(stringResource(R.string.connect)) }
            }
            PairState.NeedCode -> {
                Text(stringResource(R.string.atv_code_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(input, { input = it.filter { c -> c.isLetterOrDigit() }.take(6).uppercase() }, singleLine = true,
                    label = { Text(stringResource(R.string.code)) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Button(enabled = input.length == 6, modifier = Modifier.fillMaxWidth().height(52.dp), onClick = {
                    state = PairState.Working
                    scope.launch {
                        if (atv!!.finish(input)) finish() else { error = "code"; state = PairState.Failed }
                    }
                }) { Text(stringResource(R.string.connect)) }
            }
            PairState.Failed -> {
                Text(stringResource(when (error) {
                    "denied" -> R.string.err_denied; "timeout" -> R.string.err_timeout; "code" -> R.string.err_code; else -> R.string.err_unreachable
                }), style = MaterialTheme.typography.bodyLarge, color = C.yellow)
                Spacer(Modifier.height(20.dp))
                Button(onClick = { input = ""; state = if (cand.proto == NetProto.SONY) PairState.NeedKey else PairState.Working; attempt++ },
                    modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.retry_connect)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.other_tv)) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
