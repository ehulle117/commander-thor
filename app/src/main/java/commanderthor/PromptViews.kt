package commanderthor

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Bottom-screen UI for whatever Forge is asking. Long-press an item that is a card to see its text. */
@Composable
fun PromptView(gui: ComposeGuiGame, p: Prompt) {
    val detail by GameSession.detail.collectAsStateWithLifecycle()
    LaunchedEffect(p) { Nav.home(Nav.Screen.Bottom) } // answer here; the board stays reachable with Up
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p.title.isNotBlank()) Text(p.title, style = MaterialTheme.typography.titleMedium)
        // key(p): fresh local state for every new question
        androidx.compose.runtime.key(p) {
            Column(Modifier.weight(1f)) {
                when (p) {
                    is Prompt.Choose -> ChooseView(p)
                    is Prompt.Order -> OrderView(p)
                    is Prompt.Options -> OptionsView(p)
                    is Prompt.Input -> InputView(p)
                    is Prompt.Distribute -> DistributeView(p)
                }
            }
        }
        detail?.let { c ->
            HorizontalDivider()
            ZoomView(gui, c, Modifier.height(170.dp))
        }
    }
}

@Composable
private fun ItemRow(item: Prompt.Item, key: Any, modifier: Modifier = Modifier, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().nav(key, onZoom = item.card?.let { c -> { zoom(c) } }, onActivate = onClick).combinedClickable(onClick = onClick,
            onLongClick = { item.card?.let { GameSession.detail.value = it } }).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(item.label, Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun ChooseView(p: Prompt.Choose) {
    val reveal = p.min < 0 && p.max < 0
    val picked = remember { mutableStateListOf<Int>() }
    val single = p.max == 1 && !reveal
    Column(Modifier.fillMaxSize()) {
        if (!reveal) Text(if (p.min == p.max) "Choose ${p.min}" else "Choose ${p.min} to ${p.max}", fontSize = 12.sp, color = Color.LightGray)
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(p.items) { i, item ->
                ItemRow(item, "c" to i, onClick = {
                    when {
                        reveal -> Unit
                        single -> Prompts.answer(listOf(i)) // one tap answers a pick-one question
                        i in picked -> picked.remove(i)
                        picked.size < p.max -> picked.add(i)
                    }
                }) { if (!reveal && !single) Checkbox(i in picked, null) }
            }
        }
        val okEnabled = reveal || picked.size in p.min..p.max
        val okAction = { Prompts.answer(if (reveal) emptyList() else picked.toList()) }
        NavKey(Nav.Btn.X) { if (!single && okEnabled) okAction() }
        NavKey(Nav.Btn.B) { if (reveal || p.min == 0) Prompts.answer(emptyList<Int>()) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (reveal || !single) NavButton("OK (X)", key = "ok", enabled = okEnabled, onClick = okAction)
            if (!reveal && p.min == 0) NavButton("None (B)", key = "none", outlined = true) { Prompts.answer(emptyList<Int>()) }
        }
    }
}

@Composable
private fun OrderView(p: Prompt.Order) {
    // Indexes into source + dest; "chosen" starts with what Forge pre-placed in dest.
    val chosen = remember { mutableStateListOf<Int>().apply { addAll(p.source.size until p.source.size + p.dest.size) } }
    val all = p.source + p.dest
    val left = all.indices.filter { it !in chosen }
    val ok = (p.remainingMin < 0 || left.size >= p.remainingMin) && (p.remainingMax < 0 || left.size <= p.remainingMax)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Available (tap to add)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(left) { _, i -> ItemRow(all[i], "l" to i, onClick = { chosen.add(i) }) }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(p.caption.ifBlank { "Chosen" } + " (in order)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(chosen.toList()) { pos, i ->
                    ItemRow(all[i], "r" to i, onClick = { chosen.remove(i) }) {
                        val up = { chosen.removeAt(pos); chosen.add(pos - 1, i) }
                        if (pos > 0) TextButton(up, Modifier.nav("up" to i, onActivate = up)) { Text("▲") }
                    }
                }
            }
            NavKey(Nav.Btn.X) { if (ok) Prompts.answer(chosen.toList()) }
            NavButton("OK (X)", key = "ok", enabled = ok) { Prompts.answer(chosen.toList()) }
        }
    }
}

@Composable
private fun OptionsView(p: Prompt.Options) {
    NavKey(Nav.Btn.B) { if (p.cancellable) Prompts.answer(-1) }
    NavKey(Nav.Btn.X) { if (p.options.size == 1) Prompts.answer(0) } // a notice: X dismisses it
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        p.card?.let { c ->
            Text(c.currentState.name, fontWeight = FontWeight.Bold,
                modifier = Modifier.nav("card", onZoom = { zoom(c) }) { zoom(c) }.combinedClickable { zoom(c) })
        }
        Text(p.message, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            p.options.forEachIndexed { i, o -> NavButton(o, key = "o" to i) { Prompts.answer(i) } }
            if (p.cancellable) NavButton("Cancel (B)", key = "cancel", outlined = true) { Prompts.answer(-1) }
        }
    }
}

@Composable
private fun InputView(p: Prompt.Input) {
    var text by remember { mutableStateOf(p.initial) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    NavKey(Nav.Btn.X) { Prompts.answer(text) }
    NavKey(Nav.Btn.B) { Prompts.answer(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(p.message)
        OutlinedTextField(text, { text = it }, Modifier.focusRequester(field).nav("field") { field.requestFocus(); keyboard?.show() }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (p.numeric) KeyboardType.Number else KeyboardType.Text))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            p.suggestions.forEach { s -> NavButton(s, key = "s" to s, outlined = true) { Prompts.answer(s) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavButton("OK (X)", key = "ok") { Prompts.answer(text) }
            NavButton("Cancel (B)", key = "cancel", outlined = true) { Prompts.answer(null) }
        }
    }
}

@Composable
private fun DistributeView(p: Prompt.Distribute) {
    val amounts = remember { mutableStateListOf<Int>().apply { addAll(defaultSplit(p)) } }
    val left = p.total - amounts.sum()
    val ok = left == 0 && (!p.atLeastOne || amounts.all { it > 0 })
    Column(Modifier.fillMaxSize()) {
        Text("Left to assign: $left", fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(p.targets) { i, t ->
                val minus = { if (amounts[i] > 0) amounts[i]-- }
                val plus = { if (left > 0 && amounts[i] < p.maxes[i]) amounts[i]++ }
                ItemRow(t, "t" to i, onClick = {}) {
                    TextButton(minus, Modifier.nav("-" to i, onActivate = minus)) { Text("–") }
                    Text("${amounts[i]}", Modifier.width(32.dp), fontWeight = FontWeight.Bold)
                    TextButton(plus, Modifier.nav("+" to i, onActivate = plus)) { Text("+") }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavKey(Nav.Btn.X) { if (ok) Prompts.answer(amounts.toList()) }
            NavKey(Nav.Btn.B) { if (p.skippable) Prompts.answer(null) }
            NavButton("OK (X)", key = "ok", enabled = ok) { Prompts.answer(amounts.toList()) }
            if (p.skippable) NavButton("Skip (B)", key = "skip", outlined = true) { Prompts.answer(null) }
        }
    }
}

/**
 * Starting split the player can just accept: lethal damage to each creature in order, the
 * rest to the last target (for combat, the player when trample applies). Same rule Forge's AI uses.
 * ponytail: lethal ignores deathtouch/indestructible; the player can adjust before OK.
 */
private fun defaultSplit(p: Prompt.Distribute): List<Int> {
    var left = p.total
    val out = MutableList(p.targets.size) { 0 }
    p.targets.forEachIndexed { i, t ->
        val s = t.card?.currentState
        val need = if (s != null && s.type.isCreature) (s.toughness - (t.card.damage)).coerceAtLeast(1) else (if (p.atLeastOne) 1 else 0)
        out[i] = minOf(need, left, p.maxes[i]); left -= out[i]
    }
    if (left > 0 && out.isNotEmpty()) out[out.lastIndex] += left
    return out
}
