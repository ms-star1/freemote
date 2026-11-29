package ch.msstar.freemote

import androidx.compose.ui.res.stringResource
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri


fun Modifier.semanticsButton(label: String, selected: Boolean = false, onClick: () -> Unit): Modifier =
    this.semantics { if (selected) this.selected = true }
        .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(C.bg).statusBarsPadding().height(60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
        } else Spacer(Modifier.width(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
fun DevicesScreen(store: Store, onBack: () -> Unit, onAdd: () -> Unit, onChangeSet: (Device) -> Unit) {
    var rename by remember { mutableStateOf<Device?>(null) }
    var delete by remember { mutableStateOf<Device?>(null) }
    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column {
            TopBar(stringResource(R.string.devices), onBack)
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                items(store.devices, key = { it.id }) { d ->
                    DeviceCard(store, d, onRename = { rename = d }, onChangeSet = { onChangeSet(d) }, onDelete = { delete = d })
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = onAdd,
            icon = { Icon(Icons.Rounded.Add, null) },
            text = { Text(stringResource(R.string.add_device)) },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
        )
    }
    rename?.let { d ->
        var name by remember(d.id) { mutableStateOf(d.name) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
            confirmButton = { TextButton(onClick = { store.update(d.id, name = name); rename = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.panel,
        )
    }
    delete?.let { d ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text(stringResource(R.string.delete_title, d.name)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    store.delete(d.id); delete = null
                    if (store.devices.isEmpty()) onAdd()
                }) { Text(stringResource(R.string.delete), color = C.power) }
            },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.panel,
        )
    }
}

@Composable
private fun DeviceCard(store: Store, d: Device, onRename: () -> Unit, onChangeSet: () -> Unit, onDelete: () -> Unit) {
    val set = store.setOf(d)
    val selected = d.id == store.currentId
    var menu by remember { mutableStateOf(false) }
    Surface(
        onClick = { store.select(d.id) },
        shape = RoundedCornerShape(20.dp),
        color = if (selected) C.key else C.panel,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(C.bg), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Tv, null, tint = if (selected) C.accent else C.muted)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.brand_set, set.brand.name, set.number), style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
            if (selected) Icon(Icons.Rounded.CheckCircle, stringResource(R.string.active), tint = C.accent)
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = C.muted) }
                DropdownMenu(menu, { menu = false }, containerColor = C.panel) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.change_code_set)) }, leadingIcon = { Icon(Icons.Rounded.Tune, null) },
                        onClick = { menu = false; onChangeSet() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = C.power) }, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = C.power) },
                        onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(store: Store, tx: Transmitter, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(C.bg)) {
        TopBar(stringResource(R.string.settings), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
            Section(stringResource(R.string.section_controls))
            SwitchRow(Icons.Rounded.Vibration, stringResource(R.string.vibration), stringResource(R.string.vibration_sub), store.vibrate, store::updateVibrate)
            SwitchRow(Icons.Rounded.Repeat, stringResource(R.string.hold_repeat), stringResource(R.string.hold_repeat_sub), store.holdRepeat, store::updateHoldRepeat)

            Section(stringResource(R.string.section_ir))
            InfoRow(Icons.Rounded.SettingsRemote,
                stringResource(if (tx.hasEmitter) R.string.ir_present else R.string.ir_absent),
                if (tx.hasEmitter) tx.frequencies.ifEmpty { stringResource(R.string.ir_freq_unknown) }
                else stringResource(R.string.ir_absent_sub))

            Section(stringResource(R.string.section_about))
            InfoRow(null, stringResource(R.string.version, appVersion(context)), stringResource(R.string.about_text))
            InfoRow(null, stringResource(R.string.ir_codes), stringResource(R.string.ir_codes_text),
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/Lucaslhm/Flipper-IRDB".toUri())) })
            InfoRow(null, stringResource(R.string.brands), stringResource(R.string.brands_text))
            Spacer(Modifier.height(32.dp))
        }
    }
}

private fun appVersion(context: android.content.Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = C.accent, modifier = Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp))
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(onClick = { onChange(!checked) }, shape = RoundedCornerShape(18.dp), color = C.panel, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = C.muted)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
            Switch(checked, onChange)
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector?, title: String, sub: String, onClick: (() -> Unit)? = null) {
    val m = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    val content: @Composable () -> Unit = {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = C.muted); Spacer(Modifier.width(16.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(sub, style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
        }
    }
    if (onClick != null) Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = C.panel, modifier = m) { content() }
    else Surface(shape = RoundedCornerShape(18.dp), color = C.panel, modifier = m) { content() }
}
