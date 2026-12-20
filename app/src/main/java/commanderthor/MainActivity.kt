package commanderthor

import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Top screen = the activity. Bottom screen = a Presentation on the Thor's second display
 * (found in Phase 0 as a presentation display). Without one, both panes share one screen.
 */
class MainActivity : ComponentActivity() {
    private var bottom: Presentation? = null
    private var lastKey by mutableStateOf("none")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ForgeEngine.start(this)
        bottom = showBottomScreen()
        val dualScreen = bottom != null
        setContent {
            Theme {
                if (dualScreen) TopScreen() else Column {
                    Box(Modifier.weight(1f)) { TopScreen() }
                    Box(Modifier.weight(1f)) { BottomScreen() }
                }
            }
        }
    }

    override fun onDestroy() {
        bottom?.dismiss()
        super.onDestroy()
    }

    private fun showBottomScreen(): Presentation? {
        val display = getSystemService(DisplayManager::class.java)
            .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull() ?: return null
        val activity = this
        return object : Presentation(this, display) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                // A Presentation is a Dialog: Compose needs the activity's lifecycle owners on its window.
                window!!.decorView.apply {
                    setViewTreeLifecycleOwner(activity)
                    setViewTreeViewModelStoreOwner(activity)
                    setViewTreeSavedStateRegistryOwner(activity)
                }
                setContentView(ComposeView(context).apply { setContent { Theme { BottomScreen() } } })
            }

            // Key focus follows the last-touched screen (Phase 0), so both windows share one handler.
            override fun dispatchKeyEvent(event: KeyEvent) = onKey(event) || super.dispatchKeyEvent(event)
        }.also { it.show() }
    }

    override fun dispatchKeyEvent(event: KeyEvent) = onKey(event) || super.dispatchKeyEvent(event)

    /**
     * Consumes every gamepad button: Android turns unconsumed ones into other keys
     * (B -> Back, which closes the app). Real controls come in Phase 4.
     */
    private fun onKey(e: KeyEvent): Boolean {
        if (!KeyEvent.isGamepadButton(e.keyCode)) return false
        if (e.action == KeyEvent.ACTION_DOWN) lastKey = KeyEvent.keyCodeToString(e.keyCode)
        return true
    }

    @Composable
    private fun TopScreen() {
        val state by ForgeEngine.state.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Commander Thor", style = MaterialTheme.typography.displaySmall)
            Text(
                when (val s = state) {
                    is ForgeEngine.State.Loading -> "${s.step}…"
                    is ForgeEngine.State.Ready ->
                        "Engine ready: ${"%,d".format(s.cards)} cards, ${s.precons} Commander precons " +
                            "(unpack ${s.unpackMs} ms, load ${s.initMs} ms)"
                    is ForgeEngine.State.Failed -> "Engine failed:\n${s.error}"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }

    @Composable
    private fun BottomScreen() {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Bottom screen", style = MaterialTheme.typography.headlineMedium)
                Text("Last button: $lastKey", Modifier.fillMaxWidth().padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }

    @Composable
    private fun Theme(content: @Composable () -> Unit) =
        MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize(), content = content) }
}
