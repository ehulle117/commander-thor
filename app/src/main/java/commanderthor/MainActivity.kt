package commanderthor

import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import android.view.KeyEvent
import android.view.WindowManager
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

    // Deck import from a file (.txt, .dck, .dek...): the system picker has no reliable MIME types for these, so allow any.
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val bytes = contentResolver.openInputStream(uri)?.use { it.readNBytes(1 shl 20) } ?: return@registerForActivityResult // decklists are tiny
        Lobby.fileOpened(name, bytes.decodeToString())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // AI turns can run longer than the screen timeout
        ForgeEngine.start(this)
        TestHook.register(this)
        Lobby.openFile = { openFile.launch(arrayOf("*/*")) }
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
        Lobby.openFile = null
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
     * (B -> Back, which closes the app). For now A = OK and B = Cancel; full controls come in Phase 4.
     */
    private fun onKey(e: KeyEvent): Boolean {
        if (!KeyEvent.isGamepadButton(e.keyCode)) return false
        val gui = GameSession.gui.value
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && gui != null && Prompts.current.value == null) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> if (gui.buttons.value.okEnabled) act(gui) { it.selectButtonOk() }
                KeyEvent.KEYCODE_BUTTON_B -> if (gui.buttons.value.cancelEnabled) act(gui) { it.selectButtonCancel() }
            }
        }
        return true
    }

    @Composable
    private fun Theme(content: @Composable () -> Unit) =
        MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize(), content = content) }
}
