package commanderthor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.game.card.CardView
import forge.interfaces.IGameController
import forge.util.ThreadUtil

// Colors for selection state (Forge's convention: selectable = can be picked now, chosen = already picked).
val Selectable = Color(0xFF4CAF50)
val Chosen = Color(0xFFFFC107)
private val Attacking = Color(0xFFE53935)

/** Runs a player action on Forge's game thread, as Forge's own UIs do (it may block for prompts). */
fun act(gui: ComposeGuiGame, action: (IGameController) -> Unit) =
    ThreadUtil.invokeInGameThread { gui.gameController?.let(action) }

/** Shows [c] large on the bottom screen, or closes it if it's already shown (Y / long-press). */
fun zoom(c: CardView) { GameSession.detail.value = if (GameSession.detail.value?.id == c.id) null else c }

/** A button the controller can reach. */
@Composable
fun NavButton(text: String, key: Any = text, enabled: Boolean = true, outlined: Boolean = false, onClick: () -> Unit) {
    val m = Modifier.nav(key, enabled, onActivate = onClick)
    if (outlined) OutlinedButton(onClick, m, enabled) { Text(text) } else Button(onClick, m, enabled) { Text(text) }
}

// ---------------------------------------------------------------- top screen

@Composable
fun TopScreen() {
    val gui by GameSession.gui.collectAsStateWithLifecycle()
    val board by GameSession.board.collectAsStateWithLifecycle()
    val g = gui
    val b = board
    if (g == null) LobbyTop { StartInfo() }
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
                        "Choose your deck and opponents, or import your own deck."
                is ForgeEngine.State.Failed -> "Engine failed:\n${s.error}"
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Text("Controller: D-pad moves (past the edge to the other screen), A selects, B back/cancel, X OK, " +
            "Y zooms a card, L1/R1 jump to the top/bottom screen, Start jumps to Quit.", color = Color.Gray)
    }
}

/** A graveyard or exile opened from a player's header. */
private data class ZoneView(val title: String, val cards: List<CardView>)

@Composable
private fun BoardView(gui: ComposeGuiGame, b: BoardUi) {
    var zone by remember { mutableStateOf<ZoneView?>(null) }
    val openZone: (ZoneView) -> Unit = { zone = it }
    BoxWithConstraints {
    val roomForLog = maxWidth >= 800.dp // a phone's board is narrower: the log goes, graveyards still open there
    Row(Modifier.fillMaxSize().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Opponents in a row on top, the stack and phase in the middle, your battlefield below.
            Row(Modifier.weight(0.44f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                b.players.drop(1).forEach { PlayerPanel(gui, it, Modifier.weight(1f), openZone) }
            }
            Middle(gui, b)
            b.players.firstOrNull()?.let { PlayerPanel(gui, it, Modifier.weight(0.56f), openZone) }
        }
        val z = zone
        if (z != null || roomForLog) Box(Modifier.width(170.dp).fillMaxHeight()) {
            if (z != null) ZonePanel(gui, z) { zone = null }
            else LazyColumn {
                items(b.log) { Text(it, fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.padding(bottom = 2.dp)) }
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Middle(gui: ComposeGuiGame, b: BoardUi) {
    Row(Modifier.fillMaxWidth().heightIn(max = 64.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column {
            Text("Turn ${b.turn}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(b.phase, fontSize = 11.sp, maxLines = 1)
        }
        if (b.stack.isNotEmpty()) Text("Stack ▸", fontSize = 11.sp, color = Color.Gray)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            b.stack.take(4).forEach { s ->
                val pick = { act(gui) { it.selectStackItem(s.view) } }
                Text(s.text, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                        .border(1.dp, if (s.selectable) Selectable else Color.Gray, RoundedCornerShape(4.dp))
                        .nav("stack" to s.view.id, onZoom = s.view.sourceCard?.let { c -> { zoom(c) } }, onActivate = pick)
                        .combinedClickable(onClick = pick, onLongClick = { s.view.sourceCard?.let(::zoom) })
                        .padding(3.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerPanel(gui: ComposeGuiGame, p: PlayerUi, modifier: Modifier, openZone: (ZoneView) -> Unit) {
    val border = when {
        p.chosen -> Chosen
        p.selectable -> Selectable
        p.isActive -> MaterialTheme.colorScheme.primary
        else -> Color.DarkGray
    }
    Column(modifier.fillMaxSize().border(if (p.isActive || p.selectable) 2.dp else 1.dp, border, RoundedCornerShape(6.dp)).padding(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            // The name and life: tap to pick this player (targets, attacking a player).
            val pickPlayer = { act(gui) { it.selectPlayer(p.view, null) } }
            Row(Modifier.weight(1f, fill = false).nav("player" to p.view.id, onActivate = pickPlayer).combinedClickable(onClick = pickPlayer).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(p.name + if (p.lost) " (out)" else "", fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("♥ ${p.life}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            if (p.counters.isNotEmpty()) Text(p.counters, fontSize = 11.sp, color = Attacking, maxLines = 1)
            Text("✋${p.hand} 📚${p.library}", fontSize = 11.sp, maxLines = 1)
            ZoneLink("gy ${p.graveyard.size}", ZoneView("${p.name}: graveyard", p.graveyard), openZone)
            if (p.exile.isNotEmpty()) ZoneLink("ex ${p.exile.size}", ZoneView("${p.name}: exile", p.exile), openZone)
        }
        if (p.mana.isNotEmpty()) Text("pool ${p.mana}", fontSize = 11.sp, color = Chosen)
        p.commanderInfo.forEach { Text(it, fontSize = 10.sp, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                (p.command + p.permanents + p.lands).forEach { CardChip(gui, it) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoneLink(label: String, z: ZoneView, open: (ZoneView) -> Unit) =
    Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.nav(z.title) { open(z) }.combinedClickable { open(z) }.padding(2.dp))

/** A graveyard or exile, in the log's place: pick a card to use it (flashback etc.), Y/long-press for details. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZonePanel(gui: ComposeGuiGame, z: ZoneView, onClose: () -> Unit) {
    // With the controller, focus goes into the panel and back to its link afterwards.
    LaunchedEffect(z.title) { if (Nav.visible) Nav.focusKey("zone-close") }
    val close = { onClose(); if (Nav.visible) Nav.focusKey(z.title) }
    NavKey(Nav.Btn.B, close)
    Column(Modifier.fillMaxSize().border(1.dp, Color.Gray, RoundedCornerShape(6.dp)).padding(4.dp)) {
        Text(z.title, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        NavButton("Close", key = "zone-close", outlined = true, onClick = close)
        if (z.cards.isEmpty()) Text("Empty", color = Color.Gray)
        LazyColumn(Modifier.weight(1f)) {
            items(z.cards) { c ->
                val use = { act(gui) { it.selectCard(c, null, null) } }
                Text(c.currentState.name, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                    .nav("zone" to c.id, onZoom = { zoom(c) }, onActivate = use)
                    .combinedClickable(onClick = use, onLongClick = { zoom(c) }).padding(4.dp))
            }
        }
    }
}

private fun borderOf(c: CardUi) = when {
    c.chosen -> Chosen
    c.attacking -> Attacking
    c.selectable -> Selectable
    else -> Color.Gray
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardChip(gui: ComposeGuiGame, c: CardUi) {
    val pick = { act(gui) { it.selectCard(c.view, null, null) } }
    Column(
        Modifier.width(88.dp)
            .nav(c.view.id, onZoom = { zoom(c.view) }, onActivate = pick)
            .border(BorderStroke(if (c.selectable || c.chosen || c.attacking) 2.dp else 1.dp, borderOf(c)), RoundedCornerShape(4.dp))
            .background(if (c.tapped) Color(0xFF2A2A2A) else Color(0xFF3A3F4A), RoundedCornerShape(4.dp))
            .combinedClickable(onClick = pick, onLongClick = { zoom(c.view) })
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
        g == null -> LobbyBottom()
        p != null -> PromptView(g, p)
        else -> Controls(g)
    }
}

@Composable
private fun Controls(gui: ComposeGuiGame) {
    val board by GameSession.board.collectAsStateWithLifecycle()
    val message by gui.prompt.collectAsStateWithLifecycle()
    val buttons by gui.buttons.collectAsStateWithLifecycle()
    val detail by GameSession.detail.collectAsStateWithLifecycle()
    val b = board
    val ok = { act(gui) { it.selectButtonOk() } }
    val cancel = { act(gui) { it.selectButtonCancel() } }
    NavKey(Nav.Btn.X) { if (buttons.okEnabled) ok() }
    NavKey(Nav.Btn.B) { if (detail != null) GameSession.detail.value = null else if (buttons.cancelEnabled) cancel() }
    NavKey(Nav.Btn.Start) { Nav.focusKey("quit") }

    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (b?.gameOver == true) {
            Text("Game over. ${b.winner?.let { "$it won." } ?: "Draw."}", style = MaterialTheme.typography.titleLarge)
            NavButton("Back to deck list") { GameSession.quit() }
        }
        Text(message, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState()))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NavButton(buttons.ok + " (X)", key = "ok", enabled = buttons.okEnabled, onClick = ok)
            NavButton(buttons.cancel + " (B)", key = "cancel", enabled = buttons.cancelEnabled, outlined = true, onClick = cancel)
            ConfirmButton("Quit", "Tap again to quit", navKey = "quit") { GameSession.quit() }
            b?.players?.firstOrNull()?.mana?.takeIf { it.isNotEmpty() }?.let { Text("Pool: $it", color = Chosen) }
        }
        val d = detail
        if (d != null) ZoomView(gui, d, Modifier.weight(1f))
        else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                b?.hand?.forEach { HandCard(gui, it) }
            }
        }
    }
}

/** A card in your hand: its Scryfall image when there is one, else name, cost and type. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HandCard(gui: ComposeGuiGame, c: CardUi) {
    val pick = { act(gui) { it.selectCard(c.view, null, null) } }
    val img = Images.of(c.view)
    Box(
        Modifier.width(100.dp).aspectRatio(0.716f)
            .nav(c.view.id, onZoom = { zoom(c.view) }, onActivate = pick)
            .border(BorderStroke(if (c.selectable || c.chosen) 3.dp else 1.dp, borderOf(c)), RoundedCornerShape(5.dp))
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xFF3A3F4A))
            .combinedClickable(onClick = pick, onLongClick = { zoom(c.view) })
    ) {
        if (img != null) Image(img, c.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.padding(4.dp)) {
            Text(c.name, fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(c.view.currentState.manaCost?.toString().orEmpty(), fontSize = 11.sp, color = Color.LightGray)
            Text(c.view.currentState.type?.toString().orEmpty(), fontSize = 10.sp, lineHeight = 11.sp, color = Color.LightGray, maxLines = 3)
            if (c.stats.isNotEmpty()) Text(c.stats, fontSize = 11.sp)
        }
    }
}

/** The zoomed card: image on the left, Forge's full text on the right. Tap, B or Y closes it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZoomView(gui: ComposeGuiGame, c: CardView, modifier: Modifier) {
    val img = Images.of(c)
    Row(modifier.fillMaxWidth().combinedClickable { GameSession.detail.value = null }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (img != null) Image(img, c.currentState.name, Modifier.fillMaxHeight().aspectRatio(0.716f).clip(RoundedCornerShape(8.dp)))
        Text(Board.details(gui, c), fontSize = 13.sp, lineHeight = 16.sp,
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()))
    }
}

