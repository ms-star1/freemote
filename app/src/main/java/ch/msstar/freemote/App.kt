package ch.msstar.freemote

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Bildschirme: "remote", "devices", "settings", "wizard" (neues Gerät) oder "wizard:<id>" (Satz ändern). */
@Composable
fun FreemoteApp(store: Store, tx: Transmitter) {
    val scope = rememberCoroutineScope()
    val ctl = remember { RemoteController(tx, store, scope) }
    var screen by rememberSaveable { mutableStateOf(if (store.devices.isEmpty()) "wizard" else "remote") }
    if (store.devices.isEmpty() && !screen.startsWith("wizard")) screen = "wizard"

    val home = { screen = "remote" }
    if (screen != "remote" && !(screen == "wizard" && store.devices.isEmpty())) {
        BackHandler { screen = if (screen.startsWith("wizard:")) "devices" else "remote" }
    }

    FreemoteTheme {
        AnimatedContent(screen, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "screen") { s ->
            when {
                s == "remote" -> RemoteScreen(store, ctl,
                    onDevices = { screen = "devices" }, onAddDevice = { screen = "wizard" }, onSettings = { screen = "settings" })
                s == "devices" -> DevicesScreen(store, onBack = home, onAdd = { screen = "wizard" },
                    onChangeSet = { screen = "wizard:${it.id}" })
                s == "settings" -> SettingsScreen(store, tx, onBack = home)
                s.startsWith("wizard") -> {
                    val editing = s.removePrefix("wizard").removePrefix(":").takeIf { it.isNotEmpty() }
                        ?.let { id -> store.devices.firstOrNull { it.id == id } }
                    WizardScreen(store, ctl, editing,
                        onClose = if (store.devices.isEmpty()) null else ({ screen = if (editing != null) "devices" else "remote" }),
                        onDone = home)
                }
            }
        }
    }
}
