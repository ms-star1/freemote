package ch.msstar.freemote

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private enum class Step { Brand, Mode, NetScan, NetPair, Test, Auto, Failed, Name }

/**
 * Geräte-Assistent: Marke wählen, Code-Sätze durchprobieren (von Hand oder automatisch), benennen.
 * [editing] = bestehendes Gerät, dessen Code-Satz neu gesucht wird.
 */
@Composable
fun WizardScreen(
    store: Store,
    ctl: RemoteController,
    editing: Device?,
    onClose: (() -> Unit)?,
    onDone: () -> Unit,
) {
    val firstRun = store.devices.isEmpty()
    val startSet = editing?.let { store.setOf(it) }
    var step by rememberSaveable { mutableStateOf(if (startSet != null) Step.Test else Step.Brand) }
    var brandId by rememberSaveable { mutableStateOf(startSet?.brand?.id) }
    var index by rememberSaveable { mutableIntStateOf(startSet?.let { it.number - 1 } ?: 0) }
    var autoStopped by rememberSaveable { mutableStateOf(false) }
    var cand by remember { mutableStateOf<NetCandidate?>(null) }
    var link by remember { mutableStateOf<NetLink?>(null) }
    val brand = store.brands.firstOrNull { it.id == brandId }

    val back: (() -> Unit)? = when (step) {
        Step.Brand -> onClose
        Step.Mode -> { { step = Step.Brand } }
        Step.NetScan -> { { step = Step.Mode } }
        Step.NetPair -> { { step = Step.NetScan } }
        Step.Test, Step.Failed -> { { step = if (editing != null) Step.Brand else Step.Mode; autoStopped = false } }
        Step.Auto -> { { step = Step.Test } }
        Step.Name -> { { step = if (link != null) Step.NetScan else Step.Test } }
    }
    if (back != null) androidx.activity.compose.BackHandler(onBack = back)

    Column(Modifier.fillMaxSize().background(C.bg)) {
        TopBar(
            title = when (step) {
                Step.Brand -> stringResource(if (editing != null) R.string.change_code_set else R.string.add_device)
                Step.Name -> stringResource(R.string.almost_done)
                else -> brand?.name ?: ""
            },
            onBack = back,
        )
        AnimatedContent(step, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "step") { s ->
            when (s) {
                Step.Brand -> BrandStep(store, firstRun) { b ->
                    brandId = b.id; index = 0; autoStopped = false; link = null
                    // Beim Neu-Suchen eines Code-Satzes gibt es nur IR
                    step = if (editing != null) Step.Test else Step.Mode
                }
                Step.Mode -> ModeStep(ctl.hasEmitter, onIr = { step = Step.Test }, onWifi = { step = Step.NetScan })
                Step.NetScan -> brand?.let { b -> NetScanStep(b) { c -> cand = c; link = null; step = Step.NetPair } }
                Step.NetPair -> cand?.let { c -> NetPairStep(c, onBack = { step = Step.NetScan }) { l -> link = l; step = Step.Name } }
                Step.Test -> brand?.let { b ->
                    TestStep(b, index, ctl, autoStopped,
                        onYes = { step = Step.Name },
                        onNo = { if (index + 1 < b.sets.size) { index++; autoStopped = false } else step = Step.Failed },
                        onPick = { index = it; autoStopped = false },
                        onAuto = { step = Step.Auto },
                    )
                }
                Step.Auto -> brand?.let { b ->
                    AutoStep(b, index, ctl, onStop = { i -> index = i; autoStopped = true; step = Step.Test },
                        onEnd = { step = Step.Failed })
                }
                Step.Failed -> FailedStep(onRetry = { index = 0; step = Step.Test }, onOtherBrand = { step = Step.Brand })
                Step.Name -> brand?.let { b ->
                    val l = link
                    NameStep(
                        initial = editing?.name ?: cand?.name?.takeIf { l != null && it.length > 3 && !it.startsWith("Android") }?.take(40) ?: store.suggestName(b),
                        detail = if (l != null) stringResource(R.string.found_wifi, b.name, l.proto.label)
                        else stringResource(R.string.found_detail, b.name, b.sets[index].number,
                            pluralStringResource(R.plurals.n_keys, b.sets[index].keys.size, b.sets[index].keys.size)),
                        isEdit = editing != null,
                    ) { name ->
                        val setId = b.sets[index].id
                        if (l != null) { store.add(name, b.sets.first().id, l) }
                        else if (editing != null) { store.update(editing.id, name, setId); store.select(editing.id) } else store.add(name, setId)
                        onDone()
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandStep(store: Store, firstRun: Boolean, onPick: (Brand) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.navigationBarsPadding(),
    ) {
        item(span = { GridItemSpan(2) }) {
            Column(Modifier.padding(bottom = 12.dp)) {
                if (firstRun) {
                    Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.welcome_text),
                        style = MaterialTheme.typography.bodyLarge, color = C.muted)
                    Spacer(Modifier.height(24.dp))
                }
                Text(stringResource(R.string.which_brand), style = MaterialTheme.typography.titleLarge)
            }
        }
        items(store.brands, key = { it.id }) { b ->
            Surface(
                onClick = { onPick(b) },
                shape = RoundedCornerShape(20.dp),
                color = C.panel,
                modifier = Modifier.height(108.dp).border(1.dp, C.outline, RoundedCornerShape(20.dp)),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Text(b.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
                    Text(
                        pluralStringResource(R.plurals.n_code_sets, b.sets.size, b.sets.size) + "\n" +
                            b.sets.sumOf { it.remoteCount }.let { pluralStringResource(R.plurals.n_remotes, it, it) },
                        style = MaterialTheme.typography.bodySmall, color = C.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun TestStep(
    brand: Brand, index: Int, ctl: RemoteController, autoStopped: Boolean,
    onYes: () -> Unit, onNo: () -> Unit, onPick: (Int) -> Unit, onAuto: () -> Unit,
) {
    val set = brand.sets[index]
    var tested by remember(index) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SetDots(brand.sets.size, index, onPick)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.set_x_of_y, index + 1, brand.sets.size), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(setDescription(set), style = MaterialTheme.typography.bodyMedium, color = C.muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Beam(ctl.sendCount)
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(if (autoStopped) R.string.test_hint_stopped else R.string.test_hint),
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TestKey(Key.POWER, Icons.Rounded.PowerSettingsNew, stringResource(R.string.lbl_power), set, ctl, C.power) { tested = true }
            TestKey(Key.VOL_UP, Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.lbl_vol_up), set, ctl) { tested = true }
            TestKey(Key.MUTE, Icons.AutoMirrored.Rounded.VolumeOff, stringResource(R.string.lbl_mute), set, ctl) { tested = true }
        }
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.test_tip),
            style = MaterialTheme.typography.bodySmall, color = C.muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.did_tv_react), style = MaterialTheme.typography.titleMedium,
            color = if (tested || autoStopped) C.text else C.muted)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onNo, modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp))
                Text(stringResource(if (index + 1 < brand.sets.size) R.string.no_next else R.string.no))
            }
            Button(onClick = onYes, enabled = tested || autoStopped, modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Rounded.Check, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.yes_works))
            }
        }
        if (brand.sets.size > 1) {
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onAuto) {
                Icon(Icons.Rounded.AutoMode, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.auto_search))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun setDescription(set: CodeSet): String {
    val n = set.remoteCount
    val base = pluralStringResource(R.plurals.set_fits, n, n)
    val ex = if (set.models.isEmpty()) "" else stringResource(R.string.set_examples, set.models.take(2).joinToString())
    return "$base$ex · " + pluralStringResource(R.plurals.n_keys, set.keys.size, set.keys.size)
}

@Composable
private fun SetDots(count: Int, index: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val active = i == index
            Box(
                Modifier.size(if (active) 28.dp else 10.dp, 10.dp).clip(CircleShape)
                    .background(if (active) C.accent else if (i < index) C.muted else C.key)
                    .semanticsButton(stringResource(R.string.set_n, i + 1), selected = active) { onPick(i) },
            )
        }
    }
}

@Composable
private fun TestKey(key: Key, icon: ImageVector, label: String, set: CodeSet, ctl: RemoteController,
                    color: Color = C.key, onSent: () -> Unit) {
    val enabled = set.signal(key) != null
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = { ctl.tap(key, set); onSent() },
            enabled = enabled,
            shape = CircleShape,
            color = color,
            modifier = Modifier.size(72.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, label, tint = if (enabled) Color.White else C.muted, modifier = Modifier.size(30.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = C.muted)
    }
}

/** Handy → TV mit Wellen, die bei jedem Senden kurz aufleuchten. */
@Composable
private fun Beam(sendCount: Int, active: Boolean = false) {
    var flash by remember { mutableStateOf(false) }
    LaunchedEffect(sendCount) { if (sendCount > 0) { flash = true; delay(350); flash = false } }
    val pulse by rememberInfiniteTransition(label = "beam").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Restart), label = "p",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Handy
        Box(Modifier.width(30.dp).height(52.dp).clip(RoundedCornerShape(8.dp)).background(C.key).border(2.dp, C.outline, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.TopCenter) {
            Box(Modifier.padding(top = 5.dp).size(6.dp).clip(CircleShape).background(if (flash || active) C.ir else C.outline))
        }
        Canvas(Modifier.width(110.dp).height(60.dp)) {
            val lit = flash || active
            for (i in 0..2) {
                val phase = if (active) ((pulse + i / 3f) % 1f) else (i + 1) / 3f
                val r = size.height * (0.35f + 0.9f * phase)
                val alpha = if (lit) (1f - phase).coerceIn(0.15f, 1f) else 0.18f
                drawArc(
                    color = (if (lit) C.ir else C.muted).copy(alpha = alpha),
                    startAngle = -35f, sweepAngle = 70f, useCenter = false,
                    topLeft = Offset(size.width * 0.05f - r + 10f, size.height / 2 - r), size = Size(r * 2, r * 2),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Icon(Icons.Rounded.Tv, null, tint = if (flash || active) C.text else C.muted, modifier = Modifier.size(64.dp))
    }
}

@Composable
private fun AutoStep(brand: Brand, start: Int, ctl: RemoteController, onStop: (Int) -> Unit, onEnd: () -> Unit) {
    var current by remember { mutableIntStateOf(start) }
    var progress by remember { mutableFloatStateOf(0f) }
    val count = brand.sets.size
    // Bildschirm bleibt an, solange gesucht wird
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(brand.id) {
        for (i in start until count) {
            current = i
            ctl.tap(Key.POWER, brand.sets[i])
            val steps = 30
            for (s in 1..steps) { progress = s / steps.toFloat(); delay(100) } // 3 s Zeit zum Reagieren
        }
        onEnd()
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.auto_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.auto_text),
            style = MaterialTheme.typography.bodyLarge, color = C.muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Beam(ctl.sendCount, active = true)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.set_short_x_of_y, current + 1, count), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { (current + progress) / count },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = C.accent, trackColor = C.key, drawStopIndicator = {},
        )
        Spacer(Modifier.height(36.dp))
        Button(
            onClick = { onStop(current) },
            colors = ButtonDefaults.buttonColors(containerColor = C.power),
            modifier = Modifier.fillMaxWidth().height(64.dp),
            shape = RoundedCornerShape(20.dp),
        ) { Text(stringResource(R.string.auto_stop), fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun FailedStep(onRetry: () -> Unit, onOtherBrand: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
    ) {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.failed_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        listOf(R.string.tip_1, R.string.tip_2, R.string.tip_3, R.string.tip_4).map { stringResource(it) }.forEach { tip ->
            Row(Modifier.padding(vertical = 6.dp)) {
                Box(Modifier.padding(top = 8.dp).size(6.dp).clip(CircleShape).background(C.accent))
                Spacer(Modifier.width(12.dp))
                Text(tip, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Spacer(Modifier.height(28.dp))
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.retry)) }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onOtherBrand, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.other_brand)) }
    }
}

@Composable
private fun NameStep(initial: String, detail: String, isEdit: Boolean, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.size(64.dp).clip(CircleShape).background(C.green.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, null, tint = C.green, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.found), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(detail, style = MaterialTheme.typography.bodyLarge, color = C.muted)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(40) },
            label = { Text(stringResource(R.string.name_hint)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave(name) }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = { onSave(name) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(stringResource(if (isEdit) R.string.apply else R.string.open_remote))
        }
    }
}
