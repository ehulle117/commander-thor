package commanderthor

import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
        Images.init(this)
        Settings.init(this)
        SaveGame.init(filesDir)
        TestHook.register(this)
        Lobby.openFile = { openFile.launch(arrayOf("*/*")) }
        bottom = showBottomScreen()
        val dualScreen = bottom != null
        setContent {
            Theme {
                // One screen (a phone): board on the left, the bottom screen's panel on the right,
                // and one controller screen across both, so the D-pad moves between them directly.
                if (dualScreen) Screen(Nav.Screen.Top) { TopScreen() } else Screen(Nav.Screen.Bottom) {
                    Row {
                        Box(Modifier.weight(0.6f)) { TopScreen() }
                        Box(Modifier.weight(0.4f)) { BottomScreen() }
                    }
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
                setContentView(ComposeView(context).apply { setContent { Theme { Screen(Nav.Screen.Bottom) { BottomScreen() } } } })
            }

            // Key focus follows the last-touched screen (Phase 0), so both windows share one handler.
            override fun dispatchKeyEvent(event: KeyEvent) = onKey(event) || super.dispatchKeyEvent(event)
            override fun dispatchGenericMotionEvent(event: MotionEvent) = onMotion(event) || super.dispatchGenericMotionEvent(event)
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) Nav.touched(Nav.Screen.Bottom)
                return super.dispatchTouchEvent(event)
            }
        }.also { it.show() }
    }

    override fun dispatchKeyEvent(event: KeyEvent) = onKey(event) || super.dispatchKeyEvent(event)
    override fun dispatchGenericMotionEvent(event: MotionEvent) = onMotion(event) || super.dispatchGenericMotionEvent(event)
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) Nav.touched(if (bottom != null) Nav.Screen.Top else Nav.Screen.Bottom)
        return super.dispatchTouchEvent(event)
    }

    /**
     * Consumes every gamepad button: Android turns unconsumed ones into other keys (B -> Back, which
     * closes the app). D-pad keys count only from a D-pad/gamepad, so a keyboard's arrows still edit text.
     */
    private fun onKey(e: KeyEvent): Boolean {
        val fromPad = (e.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
            (e.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Nav.Dir.Up; KeyEvent.KEYCODE_DPAD_DOWN -> Nav.Dir.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> Nav.Dir.Left; KeyEvent.KEYCODE_DPAD_RIGHT -> Nav.Dir.Right
            else -> null
        }
        if (dir != null || e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (!fromPad) return false
            if (e.action == KeyEvent.ACTION_DOWN) if (dir != null) Nav.move(dir) else if (e.repeatCount == 0) Nav.activate()
            return true
        }
        if (!KeyEvent.isGamepadButton(e.keyCode)) return false
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> Nav.activate()
            KeyEvent.KEYCODE_BUTTON_B -> Nav.press(Nav.Btn.B)
            KeyEvent.KEYCODE_BUTTON_X -> Nav.press(Nav.Btn.X)
            // The zoom hides the hand card it came from, so Y closes it whatever has focus.
            KeyEvent.KEYCODE_BUTTON_Y -> if (GameSession.detail.value != null) GameSession.detail.value = null else Nav.zoom()
            KeyEvent.KEYCODE_BUTTON_L1 -> Nav.switchTo(Nav.Screen.Top)
            KeyEvent.KEYCODE_BUTTON_R1 -> Nav.switchTo(Nav.Screen.Bottom)
            KeyEvent.KEYCODE_BUTTON_START -> Nav.press(Nav.Btn.Start)
        }
        return true
    }

    private var hat = 0 to 0
    private var stick = 0 to 0

    /** The Thor's D-pad is a hat axis (Phase 0); the left stick works too. One move per push. */
    private fun onMotion(e: MotionEvent): Boolean {
        if ((e.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        fun dirOf(x: Int, y: Int) = when { y < 0 -> Nav.Dir.Up; y > 0 -> Nav.Dir.Down; x < 0 -> Nav.Dir.Left; x > 0 -> Nav.Dir.Right; else -> null }
        fun step(v: Float, dead: Float) = if (v > dead) 1 else if (v < -dead) -1 else 0
        val h = step(e.getAxisValue(MotionEvent.AXIS_HAT_X), 0.5f) to step(e.getAxisValue(MotionEvent.AXIS_HAT_Y), 0.5f)
        val s = step(e.getAxisValue(MotionEvent.AXIS_X), 0.6f) to step(e.getAxisValue(MotionEvent.AXIS_Y), 0.6f)
        if (h != hat) { hat = h; dirOf(h.first, h.second)?.let(Nav::move) }
        if (s != stick) { stick = s; dirOf(s.first, s.second)?.let(Nav::move) }
        return true // consumed, or Android also synthesizes D-pad keys from it
    }

    @Composable
    private fun Screen(s: Nav.Screen, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalNavScreen provides s, content = content)

    @Composable
    private fun Theme(content: @Composable () -> Unit) =
        MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize(), content = content) }
}
