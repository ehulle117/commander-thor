package commanderthor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.game.card.CardView
import forge.game.player.PlayerView
import forge.interfaces.IGameController
import forge.util.ThreadUtil

// Colors for selection state (Forge's convention: selectable = can be picked now, chosen = already picked).
private val Selectable = Color(0xFF4CAF50)
private val Chosen = Color(0xFFFFC107)
private val Attacking = Color(0xFFE53935)

/** Runs a player action on Forge's game thread, as Forge's own UIs do (it may block for prompts). */
fun act(gui: ComposeGuiGame, action: (IGameController) -> Unit) =
    ThreadUtil.invokeInGameThread {
        val c = gui.gameController
        android.util.Log.i("CT", "act: controller=${c?.javaClass?.simpleName} current=${gui.currentPlayer}")
        c?.let(action)
    }

// ---------------------------------------------------------------- top screen

@Composable
fun TopScreen() {
    val gui by GameSession.gui.collectAsStateWithLifecycle()
    val board by GameSession.board.collectAsStateWithLifecycle()
    val g = gui
    val b = board
    if (g == null) StartInfo()
    else if (b == null) Box(Modifier.fillMaxSize().padding(24.dp)) { Text("Setting up the game…") }
    else BoardView(g, b)
}

@Composable
private fun StartInfo() {
    val state by ForgeEngine.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Commander Thor", style = MaterialTheme.typography.displaySmall)
        Text(
            when (val s = state) {
                is ForgeEngine.State.Loading -> "${s.step}…"
                is ForgeEngine.State.Ready ->
                    "Engine ready: ${"%,d".format(s.cards)} cards, ${s.precons} Commander precons. " +
                        "Pick your deck on the bottom screen; 3 AI opponents get random precons."
                is ForgeEngine.State.Failed -> "Engine failed:\n${s.error}"
            },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun BoardView(gui: ComposeGuiGame, b: BoardUi) {
    Row(Modifier.fillMaxSize().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Seats: opponents across the top, you bottom-left.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val p = b.players
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                p.getOrNull(1)?.let { PlayerPanel(gui, it, Modifier.weight(1f)) }
                p.getOrNull(2)?.let { PlayerPanel(gui, it, Modifier.weight(1f)) }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                p.getOrNull(0)?.let { PlayerPanel(gui, it, Modifier.weight(1f)) }
                p.getOrNull(3)?.let { PlayerPanel(gui, it, Modifier.weight(1f)) }
            }
        }
        Column(Modifier.width(190.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Turn ${b.turn}", fontWeight = FontWeight.Bold)
            Text(b.phase, fontSize = 12.sp)
            if (b.stack.isNotEmpty()) {
                HorizontalDivider()
                Text("Stack (top first)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                b.stack.forEach { s ->
                    Text(s.text, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                            .border(1.dp, if (s.selectable) Selectable else Color.Gray, RoundedCornerShape(4.dp))
                            .combinedClickable(onClick = { act(gui) { it.selectStackItem(s.view) } },
                                onLongClick = { s.view.sourceCard?.let { GameSession.detail.value = it } })
                            .padding(3.dp))
                }
            }
            HorizontalDivider()
            LazyColumn(Modifier.weight(1f)) {
                items(b.log) { Text(it, fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.padding(bottom = 2.dp)) }
            }
        }
    }
}

@Composable
private fun PlayerPanel(gui: ComposeGuiGame, p: PlayerUi, modifier: Modifier) {
    var zone by remember { mutableStateOf<Pair<String, List<CardView>>?>(null) }
    val border = when {
        p.chosen -> Chosen
        p.selectable -> Selectable
        p.isActive -> MaterialTheme.colorScheme.primary
        else -> Color.DarkGray
    }
    Column(
        modifier.fillMaxSize().border(if (p.isActive || p.selectable) 2.dp else 1.dp, border, RoundedCornerShape(6.dp))
            .padding(4.dp)
    ) {
        // Header: tap to pick this player (targets, attacking a player).
        FlowRow(
            Modifier.fillMaxWidth().combinedClickable(onClick = { act(gui) { it.selectPlayer(p.view, null) } }),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(p.name + if (p.lost) " (out)" else "", fontWeight = FontWeight.Bold, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("♥ ${p.life}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (p.counters.isNotEmpty()) Text(p.counters, fontSize = 12.sp, color = Attacking)
            Text("hand ${p.hand}", fontSize = 11.sp)
            Text("lib ${p.library}", fontSize = 11.sp)
            Text("gy ${p.graveyard.size}", fontSize = 11.sp, modifier = Modifier.combinedClickable { zone = "${p.name}: graveyard" to p.graveyard })
            if (p.exile.isNotEmpty()) Text("exile ${p.exile.size}", fontSize = 11.sp,
                modifier = Modifier.combinedClickable { zone = "${p.name}: exile" to p.exile })
            if (p.mana.isNotEmpty()) Text("pool ${p.mana}", fontSize = 11.sp, color = Chosen)
        }
        p.commanderInfo.forEach { Text(it, fontSize = 10.sp, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                (p.command + p.permanents + p.lands).forEach { CardChip(gui, it) }
            }
        }
    }
    zone?.let { (title, cards) -> ZoneDialog(gui, title, cards) { zone = null } }
}

/** A graveyard or exile: tap a card to use it (flashback etc.), long-press for details. */
@Composable
private fun ZoneDialog(gui: ComposeGuiGame, title: String, cards: List<CardView>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, title = { Text(title) },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        text = {
            LazyColumn {
                items(cards) { c ->
                    Text(c.currentState.name, Modifier.fillMaxWidth().combinedClickable(
                        onClick = { onClose(); act(gui) { it.selectCard(c, null, null) } },
                        onLongClick = { GameSession.detail.value = c }).padding(6.dp))
                }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardChip(gui: ComposeGuiGame, c: CardUi) {
    val border = when {
        c.chosen -> Chosen
        c.attacking -> Attacking
        c.selectable -> Selectable
        else -> Color.Gray
    }
    Column(
        Modifier.width(96.dp)
            .border(BorderStroke(if (c.selectable || c.chosen || c.attacking) 2.dp else 1.dp, border), RoundedCornerShape(4.dp))
            .background(if (c.tapped) Color(0xFF2A2A2A) else Color(0xFF3A3F4A), RoundedCornerShape(4.dp))
            .combinedClickable(onClick = { act(gui) { android.util.Log.i("CT", "selectCard ${c.name} -> ${it.selectCard(c.view, null, null)}") } },
                onLongClick = { GameSession.detail.value = c.view })
            .padding(3.dp)
    ) {
        Text((if (c.count > 1) "${c.count}× " else "") + c.name, fontSize = 11.sp, lineHeight = 12.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (c.tapped) Color.Gray else Color.White)
        val tags = listOfNotNull(c.stats.ifEmpty { null }, "tapped".takeIf { c.tapped }, "sick".takeIf { c.sick })
        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), fontSize = 9.sp, lineHeight = 10.sp, color = Color.LightGray)
    }
}

// ---------------------------------------------------------------- bottom screen

@Composable
fun BottomScreen() {
    val gui by GameSession.gui.collectAsStateWithLifecycle()
    val prompt by Prompts.current.collectAsStateWithLifecycle()
    val g = gui
    val p = prompt
    when {
        g == null -> DeckPicker()
        p != null -> PromptView(g, p)
        else -> Controls(g)
    }
}

@Composable
private fun DeckPicker() {
    val state by ForgeEngine.state.collectAsStateWithLifecycle()
    if (state !is ForgeEngine.State.Ready) {
        Box(Modifier.fillMaxSize().padding(24.dp)) { Text("Loading…") }
        return
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Choose your deck", style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.weight(1f)) {
            items(GameSession.precons) { file ->
                Text(GameSession.displayName(file), Modifier.fillMaxWidth()
                    .combinedClickable { GameSession.start(file) }.padding(vertical = 10.dp, horizontal = 4.dp))
            }
        }
    }
}

@Composable
private fun Controls(gui: ComposeGuiGame) {
    val board by GameSession.board.collectAsStateWithLifecycle()
    val message by gui.prompt.collectAsStateWithLifecycle()
    val buttons by gui.buttons.collectAsStateWithLifecycle()
    val detail by GameSession.detail.collectAsStateWithLifecycle()
    var confirmQuit by remember { mutableStateOf(false) }
    val b = board

    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (b?.gameOver == true) {
            Text("Game over. ${b.winner?.let { "$it won." } ?: "Draw."}", style = MaterialTheme.typography.titleLarge)
            Button({ GameSession.quit() }) { Text("Back to deck list") }
        }
        Text(message, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ act(gui) { it.selectButtonOk() } }, enabled = buttons.okEnabled) { Text(buttons.ok + " (A)") }
            OutlinedButton({ act(gui) { it.selectButtonCancel() } }, enabled = buttons.cancelEnabled) { Text(buttons.cancel + " (B)") }
            TextButton({ confirmQuit = true }) { Text("Quit") }
        }
        b?.players?.firstOrNull()?.takeIf { it.mana.isNotEmpty() }?.let { Text("Mana pool: ${it.mana}", color = Chosen) }
        Text("Your hand", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                b?.hand?.forEach { CardChip(gui, it) }
            }
        }
        detail?.let { c ->
            HorizontalDivider()
            Text(Board.details(gui, c), fontSize = 12.sp, lineHeight = 14.sp,
                modifier = Modifier.fillMaxWidth().height(150.dp).verticalScroll(rememberScrollState())
                    .combinedClickable { GameSession.detail.value = null })
        }
    }
    if (confirmQuit) AlertDialog(
        onDismissRequest = { confirmQuit = false },
        title = { Text("Quit this game?") },
        confirmButton = { TextButton({ confirmQuit = false; GameSession.quit() }) { Text("Quit") } },
        dismissButton = { TextButton({ confirmQuit = false }) { Text("Keep playing") } },
    )
}
