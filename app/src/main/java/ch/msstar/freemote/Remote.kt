package ch.msstar.freemote

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.CalendarViewDay
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Verbindet Tasten mit Sender (IR oder WLAN), Vibration und der Sende-Anzeige. */
class RemoteController(
    private val tx: Transmitter,
    private val store: Store,
    private val scope: CoroutineScope,
) {
    var set: CodeSet? by mutableStateOf(null)
    /** Treiber des aktuellen Geräts, wenn es per WLAN gesteuert wird. */
    var driver: TvDriver? by mutableStateOf(null); private set
    private var driverFor: String? = null
    /** Letzter WLAN-Versuch ist fehlgeschlagen (Fernseher aus, anderes WLAN ...). */
    var netError by mutableStateOf(false); private set
    /** Zählt hoch bei jedem gesendeten Rahmen (für die IR-Lampe). */
    var sendCount by mutableIntStateOf(0); private set
    val hasEmitter get() = tx.hasEmitter

    /** Stellt auf das aktuelle Gerät um; baut bei WLAN-Geräten den Treiber auf und verbindet schon vorab. */
    fun bind(device: Device) {
        val key = device.id + "|" + device.net?.proto + device.net?.host
        if (key == driverFor) return
        driverFor = key
        driver?.close()
        netError = false
        val link = device.net
        driver = link?.let { l ->
            NetDrivers.create(l).also { d ->
                d.onSecret = { store.updateSecret(device.id, it) }
                scope.launch { runCatching { d.connect() } }
            }
        }
    }

    fun has(key: Key) = driver?.supports(key) ?: (set?.signal(key) != null)

    /** Tippen: neues Toggle-Bit, Vibration, einmal senden. Mit [codeSet] immer IR (Assistent). */
    fun tap(key: Key, codeSet: CodeSet? = null) {
        val d = if (codeSet == null) driver else null
        if (d != null) {
            if (store.vibrate) tx.buzz(key == Key.POWER)
            scope.launch { if (d.send(key)) { sendCount++; netError = false } else netError = true }
            return
        }
        val sig = (codeSet ?: set)?.signal(key) ?: return
        tx.newPress()
        if (store.vibrate) tx.buzz(key == Key.POWER)
        scope.launch { if (tx.send(sig)) sendCount++ }
    }

    /** Gedrückthalten: gleiches Toggle-Bit, wiederholt senden. */
    suspend fun repeatWhileHeld(key: Key) {
        if (!key.repeat || !store.holdRepeat) return
        val d = driver
        if (d != null) {
            delay(420)
            while (scope.isActive) {
                if (d.send(key)) sendCount++ else { netError = true; return }
                delay(120)
            }
            return
        }
        val sig = set?.signal(key) ?: return
        delay(420)
        while (scope.isActive) {
            if (tx.send(sig)) sendCount++ else delay(120)
            delay(45)
        }
    }
}

/**
 * Tastenfläche: reagiert beim Antippen sofort, wiederholt beim Halten,
 * ist für TalkBack ein normaler Knopf. Fehlt die Taste im Code-Satz, ist sie abgeblendet.
 */
@Composable
fun KeyArea(
    key: Key,
    ctl: RemoteController,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    color: Color = C.key,
    pressedColor: Color = C.keyPressed,
    content: @Composable () -> Unit,
) {
    val enabled = ctl.has(key)
    val desc = keyName(key)
    var pressed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val bg by animateColorAsState(if (pressed) pressedColor else color, tween(if (pressed) 40 else 220), label = "bg")
    val s by animateFloatAsState(if (pressed) 0.94f else 1f, tween(if (pressed) 40 else 160), label = "scale")
    Box(
        modifier
            .scale(s)
            .alpha(if (enabled) 1f else 0.28f)
            .clip(shape)
            .background(bg)
            .semantics {
                role = Role.Button
                contentDescription = desc
                if (enabled) onClick { ctl.tap(key); true } else disabled()
            }
            .pointerInput(key, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    ctl.tap(key)
                    val job = scope.launch { ctl.repeatWhileHeld(key) }
                    waitForUpOrCancellation()
                    job.cancel()
                    pressed = false
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun KeyIcon(icon: ImageVector, tint: Color = C.text, size: Dp = 26.dp) =
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size))

/** Runde Taste mit Symbol und kleiner Beschriftung darunter. */
@Composable
private fun RoundKey(key: Key, icon: ImageVector, label: String, ctl: RemoteController, size: Dp = 56.dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        KeyArea(key, ctl, Modifier.size(size)) { KeyIcon(icon) }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = C.muted)
    }
}

@Composable
fun RemoteScreen(
    store: Store,
    ctl: RemoteController,
    onDevices: () -> Unit,
    onAddDevice: () -> Unit,
    onSettings: () -> Unit,
) {
    val device = store.current ?: return
    val set = store.setOf(device)
    ctl.set = set
    ctl.bind(device)
    Column(Modifier.fillMaxSize().background(C.bg)) {
        DeviceBar(store, device, set, ctl, onDevices, onAddDevice, onSettings)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (device.net == null) { if (!ctl.hasEmitter) NoIrBanner() } else NetBanners(ctl)
            Spacer(Modifier.height(12.dp))
            TopRow(ctl)
            Spacer(Modifier.height(18.dp))
            DpadSection(ctl)
            Spacer(Modifier.height(18.dp))
            RockerRow(ctl)
            Spacer(Modifier.height(22.dp))
            ExtraTabs(store, ctl)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DeviceBar(
    store: Store, device: Device, set: CodeSet, ctl: RemoteController,
    onDevices: () -> Unit, onAddDevice: () -> Unit, onSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(C.bg).statusBarsPadding().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.clip(RoundedCornerShape(14.dp)).semanticsButton(stringResource(R.string.switch_device)) { open = true }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(C.panel), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Tv, null, tint = C.accent, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(deviceLabel(device, set), style = MaterialTheme.typography.bodySmall, color = C.muted)
                }
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.UnfoldMore, null, tint = C.muted, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(open, { open = false }, containerColor = C.panel) {
                store.devices.forEach { d ->
                    val s = store.setOf(d)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(deviceLabel(d, s, short = true), style = MaterialTheme.typography.bodySmall, color = C.muted)
                            }
                        },
                        leadingIcon = { Icon(Icons.Rounded.Tv, null) },
                        trailingIcon = { if (d.id == device.id) Icon(Icons.Rounded.Check, null, tint = C.accent) },
                        onClick = { store.select(d.id); open = false },
                    )
                }
                HorizontalDivider(color = C.outline)
                DropdownMenuItem(text = { Text(stringResource(R.string.add_device)) }, leadingIcon = { Icon(Icons.Rounded.Add, null) },
                    onClick = { open = false; onAddDevice() })
                DropdownMenuItem(text = { Text(stringResource(R.string.manage_devices)) }, leadingIcon = { Icon(Icons.Rounded.Devices, null) },
                    onClick = { open = false; onDevices() })
            }
        }
        IrLamp(ctl)
        IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings), tint = C.muted) }
    }
}

/** Kleine rote Lampe, die bei jedem gesendeten Rahmen aufleuchtet. */
@Composable
private fun IrLamp(ctl: RemoteController) {
    var lit by remember { mutableStateOf(false) }
    val count = ctl.sendCount
    androidx.compose.runtime.LaunchedEffect(count) {
        if (count > 0) { lit = true; delay(90); lit = false }
    }
    val c by animateColorAsState(if (lit) C.ir else C.outline, tween(if (lit) 20 else 260), label = "ir")
    val desc = stringResource(if (ctl.driver != null) R.string.wlan_ready else if (ctl.hasEmitter) R.string.ir_ready else R.string.ir_missing)
    Box(
        Modifier.padding(horizontal = 10.dp).size(10.dp).clip(CircleShape).background(c)
            .semantics { contentDescription = desc },
    )
}

/** "Samsung · Code-Satz 2" bzw. "Samsung · WLAN". */
@Composable
fun deviceLabel(d: Device, set: CodeSet, short: Boolean = false): String = when {
    d.net != null -> stringResource(R.string.brand_wlan, set.brand.name)
    short -> stringResource(R.string.brand_set_short, set.brand.name, set.number)
    else -> stringResource(R.string.brand_set, set.brand.name, set.number)
}

/** Hinweise für WLAN-Geräte: fehlende Netzwerk-Berechtigung (Android 17) und Fernseher nicht erreichbar. */
@Composable
private fun NetBanners(ctl: RemoteController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var granted by remember { mutableStateOf(localNetworkGranted(context)) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        Surface(color = Color(0xFF3A2A12), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(stringResource(R.string.local_net_needed), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFF3E3C3))
                androidx.compose.material3.TextButton(onClick = { launcher.launch(LOCAL_NETWORK_PERMISSION) }) {
                    Text(stringResource(R.string.allow))
                }
            }
        }
    } else if (ctl.netError) {
        Surface(color = Color(0xFF3A2A12), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, tint = C.yellow)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.tv_unreachable), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFF3E3C3))
            }
        }
    }
}

@Composable
private fun NoIrBanner() {
    Surface(color = Color(0xFF3A2A12), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, null, tint = C.yellow)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.no_ir_banner),
                style = MaterialTheme.typography.bodyMedium, color = Color(0xFFF3E3C3))
        }
    }
}

@Composable
private fun TopRow(ctl: RemoteController) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            KeyArea(Key.POWER, ctl, Modifier.size(64.dp), color = C.power, pressedColor = C.powerPressed) {
                KeyIcon(Icons.Rounded.PowerSettingsNew, Color.White, 30.dp)
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.lbl_power), style = MaterialTheme.typography.labelSmall, color = C.muted)
        }
        RoundKey(Key.SOURCE, Icons.AutoMirrored.Rounded.Input, stringResource(R.string.lbl_source), ctl)
        RoundKey(Key.HOME, Icons.Rounded.Home, stringResource(R.string.lbl_home), ctl)
        RoundKey(Key.MENU, Icons.Rounded.Menu, stringResource(R.string.lbl_menu), ctl)
    }
}

@Composable
private fun DpadSection(ctl: RemoteController) {
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        CornerKey(Key.INFO, Icons.Rounded.Info, stringResource(R.string.lbl_info), ctl, Modifier.align(Alignment.TopStart))
        CornerKey(Key.TOOLS, Icons.Rounded.Tune, stringResource(R.string.lbl_options), ctl, Modifier.align(Alignment.TopEnd))
        CornerKey(Key.BACK, Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.lbl_back), ctl, Modifier.align(Alignment.BottomStart), labelTop = true)
        CornerKey(Key.EXIT, Icons.AutoMirrored.Rounded.ExitToApp, stringResource(R.string.lbl_exit), ctl, Modifier.align(Alignment.BottomEnd), labelTop = true)
        Box(
            Modifier.align(Alignment.Center).size(236.dp).clip(CircleShape).background(C.panel)
                .border(1.dp, C.outline, CircleShape),
        ) {
            val arrow = Modifier.size(78.dp)
            KeyArea(Key.UP, ctl, arrow.align(Alignment.TopCenter), color = Color.Transparent) { KeyIcon(Icons.Rounded.KeyboardArrowUp, size = 34.dp) }
            KeyArea(Key.DOWN, ctl, arrow.align(Alignment.BottomCenter), color = Color.Transparent) { KeyIcon(Icons.Rounded.KeyboardArrowDown, size = 34.dp) }
            KeyArea(Key.LEFT, ctl, arrow.align(Alignment.CenterStart), color = Color.Transparent) { KeyIcon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, size = 34.dp) }
            KeyArea(Key.RIGHT, ctl, arrow.align(Alignment.CenterEnd), color = Color.Transparent) { KeyIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, size = 34.dp) }
            KeyArea(Key.OK, ctl, Modifier.size(92.dp).align(Alignment.Center), color = C.accent, pressedColor = C.accentPressed) {
                Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
        }
    }
}

@Composable
private fun CornerKey(key: Key, icon: ImageVector, label: String, ctl: RemoteController, modifier: Modifier, labelTop: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (labelTop) { Text(label, style = MaterialTheme.typography.labelSmall, color = C.muted); Spacer(Modifier.height(6.dp)) }
        KeyArea(key, ctl, Modifier.size(48.dp)) { KeyIcon(icon, size = 22.dp) }
        if (!labelTop) { Spacer(Modifier.height(6.dp)); Text(label, style = MaterialTheme.typography.labelSmall, color = C.muted) }
    }
}

@Composable
private fun RockerRow(ctl: RemoteController) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Rocker(stringResource(R.string.lbl_vol), Key.VOL_UP, Icons.Rounded.Add, Key.VOL_DOWN, Icons.Rounded.Remove, ctl)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PillKey(Key.MUTE, Icons.AutoMirrored.Rounded.VolumeOff, stringResource(R.string.lbl_mute), ctl)
            PillKey(Key.GUIDE, Icons.Rounded.CalendarViewDay, stringResource(R.string.lbl_guide), ctl)
            PillKey(Key.LIST, Icons.AutoMirrored.Rounded.List, stringResource(R.string.lbl_list), ctl)
        }
        Rocker(stringResource(R.string.lbl_ch), Key.CH_UP, Icons.Rounded.KeyboardArrowUp, Key.CH_DOWN, Icons.Rounded.KeyboardArrowDown, ctl)
    }
}

@Composable
private fun Rocker(label: String, up: Key, upIcon: ImageVector, down: Key, downIcon: ImageVector, ctl: RemoteController) {
    Column(
        Modifier.width(78.dp).height(196.dp).clip(RoundedCornerShape(39.dp)).background(C.panel).border(1.dp, C.outline, RoundedCornerShape(39.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KeyArea(up, ctl, Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(topStart = 39.dp, topEnd = 39.dp), color = Color.Transparent) {
            KeyIcon(upIcon, size = 30.dp)
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = C.muted, fontWeight = FontWeight.Bold)
        KeyArea(down, ctl, Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(bottomStart = 39.dp, bottomEnd = 39.dp), color = Color.Transparent) {
            KeyIcon(downIcon, size = 30.dp)
        }
    }
}

@Composable
private fun PillKey(key: Key, icon: ImageVector, label: String, ctl: RemoteController) {
    KeyArea(key, ctl, Modifier.width(128.dp).height(48.dp), shape = RoundedCornerShape(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyIcon(icon, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private val tabs = listOf(R.string.tab_digits, R.string.tab_media, R.string.tab_apps)

@Composable
private fun ExtraTabs(store: Store, ctl: RemoteController) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.panel).padding(4.dp),
    ) {
        tabs.forEachIndexed { i, t ->
            val sel = store.tab == i
            val bg by animateColorAsState(if (sel) C.key else Color.Transparent, label = "tab")
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp)).background(bg)
                    .semanticsButton(stringResource(t), selected = sel) { store.updateTab(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(t), style = MaterialTheme.typography.labelLarge, color = if (sel) C.text else C.muted)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    when (store.tab) {
        0 -> Digits(ctl)
        1 -> Media(ctl)
        else -> Apps(ctl)
    }
}

@Composable
private fun Digits(ctl: RemoteController) {
    val rows = listOf(
        listOf(Key.D1, Key.D2, Key.D3), listOf(Key.D4, Key.D5, Key.D6),
        listOf(Key.D7, Key.D8, Key.D9), listOf(Key.PRE_CH, Key.D0, Key.TEXT),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { k ->
                    KeyArea(k, ctl, Modifier.width(92.dp).height(56.dp), shape = RoundedCornerShape(18.dp)) {
                        when (k) {
                            Key.PRE_CH -> KeyIcon(Icons.Rounded.History, size = 22.dp)
                            Key.TEXT -> Row(verticalAlignment = Alignment.CenterVertically) {
                                KeyIcon(Icons.AutoMirrored.Rounded.Article, size = 20.dp); Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.lbl_text), style = MaterialTheme.typography.labelMedium)
                            }
                            else -> Text(k.digit.orEmpty(), fontSize = 22.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Media(ctl: RemoteController) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KeyArea(Key.REW, ctl, Modifier.size(56.dp)) { KeyIcon(Icons.Rounded.FastRewind) }
            KeyArea(Key.PLAY, ctl, Modifier.size(56.dp)) { KeyIcon(Icons.Rounded.PlayArrow) }
            KeyArea(Key.PAUSE, ctl, Modifier.size(56.dp)) { KeyIcon(Icons.Rounded.Pause) }
            KeyArea(Key.STOP, ctl, Modifier.size(56.dp)) { KeyIcon(Icons.Rounded.Stop) }
            KeyArea(Key.FF, ctl, Modifier.size(56.dp)) { KeyIcon(Icons.Rounded.FastForward) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Key.RED to C.red, Key.GREEN to C.green, Key.YELLOW to C.yellow, Key.BLUE to C.blue).forEach { (k, c) ->
                KeyArea(k, ctl, Modifier.width(66.dp).height(40.dp), shape = RoundedCornerShape(14.dp)) {
                    Box(Modifier.width(34.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillKey(Key.SUBTITLE, Icons.Rounded.Subtitles, stringResource(R.string.lbl_subtitles), ctl)
            PillKey(Key.TEXT, Icons.AutoMirrored.Rounded.Article, stringResource(R.string.lbl_teletext), ctl)
        }
    }
}

@Composable
private fun Apps(ctl: RemoteController) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppKey(Key.NETFLIX, "NETFLIX", C.netflix, ctl)
        AppKey(Key.YOUTUBE, "YouTube", C.youtube, ctl)
        AppKey(Key.PRIME, "prime video", C.prime, ctl)
        if (!ctl.has(Key.NETFLIX) && !ctl.has(Key.YOUTUBE) && !ctl.has(Key.PRIME)) {
            Text(stringResource(R.string.no_app_keys), style = MaterialTheme.typography.bodySmall, color = C.muted,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
private fun AppKey(key: Key, label: String, color: Color, ctl: RemoteController) {
    KeyArea(key, ctl, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp)) {
        Text(label, color = color, fontWeight = FontWeight.Black, fontSize = 18.sp, letterSpacing = 0.5.sp)
    }
}

/** Name der Taste für TalkBack: Ziffern direkt, sonst aus den Sprachdateien. */
@Composable
fun keyName(key: Key): String = key.digit ?: stringResource(key.label)
