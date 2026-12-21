package commanderthor

import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Controller focus across both screens. Compose's own focus system works per window, and the two
 * screens are two windows (Activity + Presentation), so focus here is our own: every interactive
 * element registers its bounds with [nav], the D-pad moves to the nearest one in that direction,
 * and moving past the edge of a screen crosses to the other one (the top screen is physically above).
 * Everything runs on the main thread.
 */
object Nav {
    enum class Screen { Top, Bottom }
    enum class Dir { Up, Down, Left, Right }
    /** Buttons a screen can claim with [NavKey]. A, Y and the D-pad are handled by focus itself. */
    enum class Btn { B, X, Start, L2, R2 }

    class Target(val screen: Screen) {
        var rect = Rect.Zero
        var shown = Rect.Zero // clipped by scrolling parents
        var activate: () -> Unit = {}
        var zoom: (() -> Unit)? = null
        /** Left/right on this element change it (-1/+1) instead of moving focus. */
        var side: ((Int) -> Unit)? = null
        var bring: BringIntoViewRequester? = null
    }

    private val targets = LinkedHashMap<Any, Target>()
    private val keys = mutableMapOf<Btn, MutableList<Pair<Any, () -> Unit>>>()
    private val scope = MainScope()

    /** The focused element's key. */
    var focused by mutableStateOf<Any?>(null)
        private set
    /** The focus ring shows only while the controller is in use; touching a screen hides it. */
    var visible by mutableStateOf(false)
    var screen by mutableStateOf(Screen.Bottom)
        private set
    private var lastRect = Rect.Zero

    /** Bumped when an element moves, so overlays drawn from [rect] redraw. */
    var layoutVersion by mutableIntStateOf(0)
        private set

    fun register(key: Any, t: Target) { targets[key] = t }
    /** Where [key] is on [screen], in that window's pixels. */
    /** Where [key] is drawn on [screen]; null when it's off screen or mostly scrolled out of view (arrows skip it). */
    fun rect(key: Any, screen: Screen): Rect? = targets[key]?.takeIf { it.screen == screen && it.rect.width > 0f && it.shown.width * it.shown.height >= it.rect.width * it.rect.height / 2 }?.rect
    fun moved() { layoutVersion++ }
    fun unregister(key: Any, t: Target) { if (targets[key] === t) targets.remove(key) }

    fun claim(btn: Btn, owner: Any, action: () -> Unit) { keys.getOrPut(btn) { mutableListOf() } += owner to action }
    fun release(btn: Btn, owner: Any) { keys[btn]?.removeAll { it.first === owner } }

    /** Runs the most recently composed handler for [btn]. */
    fun press(btn: Btn): Boolean = keys[btn]?.lastOrNull()?.second?.let { it(); true } ?: false

    fun touched(s: Screen) { visible = false; screen = s }

    fun switchTo(s: Screen) {
        visible = true
        if (screen == s && current() != null) return
        screen = s
        focus(onScreen(s).minByOrNull { it.value.rect.top * 4 + it.value.rect.left }?.key)
    }

    /** Shows focus on [key] (e.g. Start -> Quit), switching screens if needed. */
    fun focusKey(key: Any) {
        val t = targets[key] ?: return
        visible = true; screen = t.screen; focus(key)
    }

    /** A new question on [s]: focus starts over there, shown on the next D-pad press. */
    fun home(s: Screen) { screen = s; focused = null; lastRect = Rect.Zero }

    fun activate() { if (show()) current()?.activate?.invoke() }
    fun zoom() { if (show()) current()?.zoom?.invoke() }

    fun move(d: Dir) {
        if (!show()) return
        val cur = current()
        cur?.side?.let { if (d == Dir.Left || d == Dir.Right) return it(if (d == Dir.Left) -1 else 1) }
        val from = cur?.rect ?: lastRect
        val here = onScreen(screen).filter { it.value !== cur }
        val best = here.filter { inDirection(from, it.value.rect, d) }.minByOrNull { score(from, it.value.rect, d) }
        if (best != null) return focus(best.key)
        // Past the edge: Up from the bottom screen lands on the top screen's lowest row, and back.
        val other = when {
            d == Dir.Up && screen == Screen.Bottom -> Screen.Top
            d == Dir.Down && screen == Screen.Top -> Screen.Bottom
            else -> return
        }
        val cands = onScreen(other).ifEmpty { return }
        val fx = (from.center.x / width(screen)).coerceIn(0f, 1f)
        val edge = if (other == Screen.Top) cands.maxOf { it.value.rect.bottom } else cands.minOf { it.value.rect.top }
        val row = cands.filter { abs((if (other == Screen.Top) it.value.rect.bottom else it.value.rect.top) - edge) < 60f }
        screen = other
        focus(row.minByOrNull { abs(it.value.rect.center.x / width(other) - fx) }?.key)
    }

    /** First D-pad/A press after touching just shows where focus is. */
    private fun show(): Boolean {
        if (visible && current() != null) return true
        visible = true
        if (current() == null) {
            val keep = lastRect
            focus(onScreen(screen).minByOrNull { (it.value.rect.center - keep.center).getDistance() }?.key)
        }
        return false
    }

    private fun current(): Target? = focused?.let { targets[it] }?.takeIf { it.screen == screen }

    private fun focus(key: Any?) {
        focused = key
        val t = key?.let { targets[it] } ?: return
        lastRect = t.rect
        t.bring?.let { scope.launch { it.bringIntoView() } } // scrolls lists so the next item comes into view
    }

    private fun onScreen(s: Screen) = targets.entries.filter { it.value.screen == s && it.value.rect.width > 0f }

    private fun width(s: Screen) = onScreen(s).maxOfOrNull { it.value.rect.right }?.coerceAtLeast(1f) ?: 1f

    private fun inDirection(a: Rect, b: Rect, d: Dir) = when (d) {
        // Wholly past the edge (a few px of overlap allowed): a taller card beside this one isn't "below" it.
        Dir.Up -> b.bottom <= a.top + 8f
        Dir.Down -> b.top >= a.bottom - 8f
        Dir.Left -> b.right <= a.left + 8f
        Dir.Right -> b.left >= a.right - 8f
    }

    /** Distance along the direction plus twice the sideways offset: prefers the item straight ahead. */
    private fun score(a: Rect, b: Rect, d: Dir): Float {
        val ahead = when (d) { Dir.Up -> a.top - b.bottom; Dir.Down -> b.top - a.bottom; Dir.Left -> a.left - b.right; Dir.Right -> b.left - a.right }
        val side = when (d) { Dir.Up, Dir.Down -> gap(a.left, a.right, b.left, b.right); else -> gap(a.top, a.bottom, b.top, b.bottom) }
        return ahead.coerceAtLeast(0f) + 2 * side
    }

    private fun gap(a0: Float, a1: Float, b0: Float, b1: Float) = maxOf(0f, b0 - a1, a0 - b1)

    /** For the test hook: what is focused. */
    /** Test hook: focus the control whose key prints as [name] (e.g. "Host game", "(seat, 1)"). */
    fun focusNamed(name: String) = targets.keys.firstOrNull { it.toString() == name }?.let(::focusKey)

    fun describe() = "screen=$screen focused=$focused visible=$visible targets=${onScreen(screen).size}"
}

val LocalNavScreen = compositionLocalOf { Nav.Screen.Bottom }
private val FocusRing = Ink.Focus

/**
 * Makes this element reachable with the controller: A runs [onActivate], Y runs [onZoom].
 * [key] must be unique among what's on screen. A disabled element isn't registered.
 */
fun Modifier.nav(key: Any, enabled: Boolean = true, onZoom: (() -> Unit)? = null, onSide: ((Int) -> Unit)? = null,
                 onActivate: () -> Unit): Modifier = composed {
    val screen = LocalNavScreen.current
    val bring = remember { BringIntoViewRequester() }
    val target = remember(key, screen) { Nav.Target(screen) }
    target.activate = rememberUpdatedState(onActivate).value
    target.zoom = onZoom
    target.side = onSide
    target.bring = bring
    DisposableEffect(key, screen, enabled) {
        if (enabled) Nav.register(key, target)
        onDispose { Nav.unregister(key, target) }
    }
    val ring = enabled && Nav.visible && Nav.focused == key && Nav.screen == screen
    bringIntoViewRequester(bring)
        .onGloballyPositioned { val r = Rect(it.positionInWindow(), it.size.toSize()); val v = it.boundsInWindow(); if (r != target.rect || v != target.shown) { target.rect = r; target.shown = v; Nav.moved() } } // unclipped, so scrolled-away items stay reachable
        .then(if (ring) Modifier.border(3.dp, FocusRing, RoundedCornerShape(6.dp)) else Modifier)
}

/** While composed, [btn] runs [action] (the newest composed claim wins). */
@Composable
fun NavKey(btn: Nav.Btn, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    val owner = remember { Any() }
    DisposableEffect(btn) {
        Nav.claim(btn, owner) { current.value() }
        onDispose { Nav.release(btn, owner) }
    }
}

