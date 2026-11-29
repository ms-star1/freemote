package ch.msstar.freemote

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Oberfläche ist immer dunkel, darum immer helle Symbole in den Systemleisten
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val brands = CodeDb.parse(assets.open("codes.txt").bufferedReader().use { it.readText() })
        val store = Store(applicationContext, brands)
        val tx = Transmitter(applicationContext)
        setContent { FreemoteApp(store, tx) }
    }
}
