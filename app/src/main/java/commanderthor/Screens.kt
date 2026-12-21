package commanderthor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.game.card.CardView
import forge.game.phase.PhaseType
import forge.game.player.PlayerView
import forge.game.zone.ZoneType
import forge.interfaces.IGameController
import forge.util.ThreadUtil
import kotlin.math.abs

// Colors for selection state (Forge's convention: selectable = can be picked now, chosen = already picked).
val Selectable = Ink.Accent
val Chosen = Ink.Picked

/** Runs a player action on Forge's game thread, as Forge's own UIs do (it may block for prompts). */
fun act(gui: ComposeGuiGame, action: (IGameController) -> Unit) {
    if (gui.offline.value) return // a joined device reconnecting: Forge would drop it
    ThreadUtil.invokeInGameThread { gui.gameController?.let(action) }
}

/** Shows [c] full screen on the bottom screen, or closes it if it's already shown (Y / long-press). */
fun zoom(c: CardView) { GameSession.detail.value = if (GameSession.detail.value?.id == c.id) null else c }

/** A button the controller can reach. */
@Composable
fun NavButton(text: String, key: Any = text, enabled: Boolean = true, outlined: Boolean = false, onClick: () -> Unit) {
    val m = Modifier.nav(key, enabled, onActivate = onClick)
    if (outlined) OutlinedButton(onClick, m, enabled) { Text(text) } else Button(onClick, m, enabled) { Text(text) }
}

private val Round = RoundedCornerShape(6.dp)

/** The colour band on a card tile. */
fun bandColor(band: Char) = when (band) {
    'W' -> Color(0xFFE6DCC0); 'U' -> Color(0xFF3F7FC4); 'B' -> Color(0xFF6B5A86); 'R' -> Color(0xFFC75A35)
    'G' -> Color(0xFF3F8F57); 'M' -> Color(0xFFC9A440); 'L' -> Color(0xFF5A6380); else -> Color(0xFF8A8F93)
}

fun borderOf(c: CardUi) = when {
    c.chosen -> Chosen
    c.attacking -> Ink.Combat
    c.selectable || c.actionable -> Selectable
    else -> Ink.Line
}

/** While you choose targets, everything you can't pick fades. */
private fun dimmed(b: BoardUi, selectable: Boolean, chosen: Boolean) = b.mode == Mode.Targeting && !selectable && !chosen

// ---------------------------------------------------------------- top screen: the table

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
            "Y shows a card full screen, L1/R1 jump to the top/bottom screen, L2/R2 switch tabs, Start jumps to Quit.",
            color = Ink.Muted)
    }
}

@Composable
private fun BoardView(gui: ComposeGuiGame, b: BoardUi) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(0.5f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                b.players.drop(1).forEach { Seat(gui, b, it, Modifier.weight(1f)) }
            }
            TurnBar(gui, b)
            b.me?.let { MyArea(gui, b, it, Modifier.weight(0.5f)) }
        }
        Arrows(b)
    }
}

private fun attacked(b: BoardUi, p: PlayerUi) = b.combat.any { (it.defender as? PlayerView)?.id == p.view.id }

private fun panelBorder(b: BoardUi, p: PlayerUi) = when {
    attacked(b, p) -> Ink.Combat
    p.chosen -> Chosen
    p.selectable -> Selectable
    p.isActive -> Ink.Muted
    else -> Ink.Line
}

/** The name and life: pick it to target the player or to attack them. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LifeBlock(gui: ComposeGuiGame, b: BoardUi, p: PlayerUi, title: String, subtitle: String) {
    val pick = { act(gui) { it.selectPlayer(p.view, null) } }
    Row(Modifier.fillMaxWidth().nav("player" to p.view.id, onActivate = pick)
        .alpha(if (dimmed(b, p.selectable, p.chosen)) .35f else 1f).combinedClickable(onClick = pick).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title + if (p.lost) " (out)" else "", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 10.sp, lineHeight = 12.sp, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${p.life}", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 22.sp,
                color = if (attacked(b, p)) Ink.Combat else Ink.Text)
        }
    }
}

/** An opponent: life, cards in each zone, commander tax and their board. */
@Composable
private fun Seat(gui: ComposeGuiGame, b: BoardUi, p: PlayerUi, modifier: Modifier) {
    val border = panelBorder(b, p)
    Column(modifier.fillMaxHeight().alpha(if (p.lost) .45f else 1f).background(Ink.Surface, Round)
        .border(if (border == Ink.Line) 1.dp else 2.dp, border, Round).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        LifeBlock(gui, b, p, p.name, p.commanders.joinToString(" + ") { it.card.name })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hand ${p.hand}", fontSize = 10.sp, color = Ink.Muted)
            Text("Library ${p.library}", fontSize = 10.sp, color = Ink.Muted)
            ZoneLink("Graveyard ${p.graveyard.size}", p, Cockpit.Tab.Graveyard)
            if (p.exile.isNotEmpty()) ZoneLink("Exile ${p.exile.size}", p, Cockpit.Tab.Exile)
            p.commanders.maxOfOrNull { it.tax }?.takeIf { it > 0 }?.let { Text("Tax +$it", fontSize = 10.sp, color = Ink.Warn) }
        }
        if (p.counters.isNotEmpty() || p.damageTaken.isNotEmpty())
            Text((listOf(p.counters).filter { it.isNotEmpty() } + p.damageTaken.map { "commander damage $it" }).joinToString(" · "),
                fontSize = 10.sp, color = Ink.Warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Attackers first, so their arrows start on screen.
            Tiles(gui, b, p.command.filter { it.view.zone == ZoneType.Command } + p.permanents.sortedBy { !it.attacking })
            Lands(gui, b, p)
        }
    }
}

@Composable
private fun Tiles(gui: ComposeGuiGame, b: BoardUi, cards: List<CardUi>) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        cards.forEach { CardTile(gui, b, it) }
    }

@Composable
private fun Lands(gui: ComposeGuiGame, b: BoardUi, p: PlayerUi) {
    if (p.lands.isEmpty()) return
    Text("Lands · ${p.untapped} untapped of ${p.landCount}", fontSize = 10.sp, color = Ink.Faint)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        p.lands.forEach { LandChip(gui, b, it) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LandChip(gui: ComposeGuiGame, b: BoardUi, c: CardUi) {
    val pick = { act(gui) { it.selectCard(c.view, null, null) } }
    val border = borderOf(c)
    Text(c.name + (if (c.count > 1) " ×${c.count}" else "") + (if (c.tapped) " · tapped" else "") +
            (if (c.extra.isNotEmpty()) " · ${c.extra}" else ""),
        fontSize = 10.sp, maxLines = 1, color = if (c.tapped) Ink.Faint else Ink.Text,
        modifier = Modifier.nav(c.view.id, onZoom = { zoom(c.view) }, onActivate = pick)
            .alpha(if (dimmed(b, c.selectable, c.chosen)) .35f else 1f)
            .border(if (border == Ink.Line) 1.dp else 2.dp, border, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = pick, onLongClick = { zoom(c.view) })
            .padding(horizontal = 7.dp, vertical = 2.dp))
}

/** A permanent: colour band, name, status and power/toughness. Tapped cards tilt and fade. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardTile(gui: ComposeGuiGame, b: BoardUi, c: CardUi, width: Int = 86) {
    val pick = { act(gui) { it.selectCard(c.view, null, null) } }
    val shape = RoundedCornerShape(5.dp)
    val border = borderOf(c)
    val (tag, tagColor) = when {
        c.attacking -> "Attacking" to Ink.Combat
        c.chosen -> "Picked" to Ink.Picked
        c.extra.isNotEmpty() -> c.extra to Ink.Warn
        c.sick -> "Summoning sick" to Ink.Faint
        c.tapped -> "Tapped" to Ink.Faint
        else -> "" to Ink.Faint
    }
    Column(
        Modifier.width(width.dp).rotate(if (c.tapped) 5f else 0f)
            .nav(c.view.id, onZoom = { zoom(c.view) }, onActivate = pick)
            .alpha(if (dimmed(b, c.selectable, c.chosen)) .35f else if (c.tapped) .7f else 1f)
            .border(BorderStroke(if (border == Ink.Line) 1.dp else 2.dp, border), shape)
            .clip(shape).background(Ink.Raised)
            .combinedClickable(onClick = pick, onLongClick = { zoom(c.view) })
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(bandColor(c.band)))
        Column(Modifier.padding(horizontal = 4.dp, vertical = 3.dp)) {
            Text((if (c.count > 1) "${c.count}× " else "") + c.name, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tag, fontSize = 8.sp, lineHeight = 9.sp, color = tagColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (c.pt.isNotEmpty()) Text(c.pt, fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoneLink(label: String, p: PlayerUi, tab: Cockpit.Tab) {
    val open = { Cockpit.show(tab, p.view.id) }
    Text(label, fontSize = 10.sp, color = Ink.Accent, maxLines = 1, softWrap = false,
        modifier = Modifier.nav("$tab" to p.view.id, onActivate = open).combinedClickable(onClick = open).padding(1.dp))
}

private val PhaseNames = listOf("Untap", "Upkeep", "Draw", "Main", "Combat", "Main 2", "End")

private fun phaseIndex(p: PhaseType?) = when (p) {
    null -> -1
    PhaseType.UNTAP -> 0; PhaseType.UPKEEP -> 1; PhaseType.DRAW -> 2; PhaseType.MAIN1 -> 3
    PhaseType.MAIN2 -> 5; PhaseType.END_OF_TURN, PhaseType.CLEANUP -> 6
    else -> 4
}

/** Turn, the seven phases with the current one lit, and the stack. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TurnBar(gui: ComposeGuiGame, b: BoardUi) {
    val cur = phaseIndex(b.phase)
    Row(Modifier.fillMaxWidth().heightIn(max = 64.dp).background(Ink.Surface, Round).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(96.dp)) {
            Text("Turn ${b.turn}", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(if (b.myTurn) "Your turn" else "${b.activeName}'s turn", fontSize = 10.sp, color = Ink.Muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            PhaseNames.forEachIndexed { i, name ->
                Text(name, fontSize = 10.sp, maxLines = 1,
                    color = when { i == cur -> Ink.Ground; i < cur -> Ink.Faint; else -> Ink.Muted },
                    fontWeight = if (i == cur) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.background(if (i == cur) Ink.Accent else Ink.Raised, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            b.stack.take(3).forEachIndexed { i, s ->
                val pick = { act(gui) { it.selectStackItem(s.view) } }
                Column(Modifier.weight(1f)
                    .border(if (s.selectable) 2.dp else 1.dp, if (s.selectable) Selectable else Ink.Line, RoundedCornerShape(4.dp))
                    .nav("stack" to s.view.id, onZoom = s.source?.let { c -> { zoom(c) } }, onActivate = pick)
                    .combinedClickable(onClick = pick, onLongClick = { s.source?.let(::zoom) })
                    .padding(horizontal = 4.dp, vertical = 2.dp)) {
                    if (i == 0) Text("Resolves next", fontSize = 8.sp, lineHeight = 9.sp, color = Ink.Accent)
                    Text(s.text, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (b.stack.size > 3) Text("+${b.stack.size - 3}", fontSize = 11.sp, color = Ink.Muted)
        }
    }
}

/** You: life and zones on the left, your board in the middle, the command zone on the right. */
@Composable
private fun MyArea(gui: ComposeGuiGame, b: BoardUi, p: PlayerUi, modifier: Modifier) {
    val border = panelBorder(b, p)
    Row(modifier.fillMaxWidth().background(Ink.Surface, Round).border(if (border == Ink.Line) 1.dp else 2.dp, border, Round)
        .padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.width(118.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LifeBlock(gui, b, p, "You", "")
            Text("Hand ${p.hand} · Library ${p.library}", fontSize = 10.sp, color = Ink.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ZoneLink("Graveyard ${p.graveyard.size}", p, Cockpit.Tab.Graveyard)
                ZoneLink("Exile ${p.exile.size}", p, Cockpit.Tab.Exile)
            }
            if (p.mana.isNotEmpty()) Text("Mana pool ${p.mana}", fontSize = 11.sp, color = Chosen)
            if (p.counters.isNotEmpty()) Text(p.counters, fontSize = 10.sp, color = Ink.Warn)
            p.damageTaken.forEach { Text("Commander damage: $it", fontSize = 10.sp, color = Ink.Warn) }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Tiles(gui, b, p.permanents)
            Lands(gui, b, p)
        }
        Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Command zone", fontSize = 10.sp, color = Ink.Faint)
            p.command.forEach { c ->
                CardTile(gui, b, c, width = 110)
                p.commanders.firstOrNull { it.card.view.id == c.view.id }?.let { cmd ->
                    val base = c.view.currentState.manaCost?.cmc ?: 0
                    Text(if (cmd.tax > 0) "Cast for ${base + cmd.tax} ($base + tax ${cmd.tax})" else "Cast for $base",
                        fontSize = 10.sp, color = if (cmd.tax > 0) Ink.Warn else Ink.Muted)
                }
            }
            // Out of the command zone (Forge's commander view doesn't track where it went).
            p.commanders.filter { cmd -> p.command.none { it.view.id == cmd.card.view.id } }.forEach {
                val base = it.card.view.currentState.manaCost?.cmc ?: 0
                Text("${it.card.name}: next cast ${base + it.tax}" + (if (it.tax > 0) " ($base + tax ${it.tax})" else ""),
                    fontSize = 10.sp, color = Ink.Muted)
            }
        }
    }
}

// ---------------------------------------------------------------- arrows

/** Where the controller's focus points at the table: bottom-screen target rows map to their card or player. */
private fun tableKey(k: Any?): Any? = when {
    k is Pair<*, *> && k.first == "t" -> k.second
    k is Pair<*, *> && k.first == "tp" -> "player" to k.second
    else -> k
}

/**
 * Drawn over the table: dotted teal from each stack item to its targets (and, while you choose
 * targets, from the source to the one in focus); coral from each attacker to whom it attacks,
 * dotted coral from each blocker to the attacker it blocks.
 */
@Composable
private fun Arrows(b: BoardUi) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val screen = LocalNavScreen.current
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        @Suppress("UNUSED_VARIABLE") val moved = Nav.layoutVersion // redraw when anything moves
        fun at(key: Any?) = key?.let { Nav.rect(it, screen) }?.translate(-origin)
        b.stack.forEach { s ->
            val from = at("stack" to s.view.id) ?: return@forEach
            s.targetCards.forEach { at(it.id)?.let { to -> arrow(from, to, Ink.Accent, dotted = true) } }
            s.targetPlayers.forEach { at("player" to it.id)?.let { to -> arrow(from, to, Ink.Accent, dotted = true) } }
        }
        if (b.mode == Mode.Targeting) {
            // From the source on the table; a spell being cast from your hand starts at your own panel.
            val from = at(b.targetSource?.id) ?: b.me?.let { at("player" to it.view.id) }
            val key = tableKey(Nav.focused)
            val legal = when (key) {
                is Int -> b.players.any { p -> (p.permanents + p.lands + p.command).any { it.view.id == key && it.selectable } }
                is Pair<*, *> -> key.first == "player" && b.players.any { it.view.id == key.second && it.selectable }
                else -> false
            }
            val to = if (legal) at(key) else null
            if (from != null && to != null && from != to) arrow(from, to, Ink.Accent, dotted = true)
        }
        b.combat.forEach { a ->
            val from = at(a.attacker.id) ?: return@forEach
            val to = when (val d = a.defender) { is PlayerView -> at("player" to d.id); is CardView -> at(d.id); else -> null }
            if (to != null) arrow(from, to, Ink.Combat, dotted = false)
            a.blockers.forEach { bl -> at(bl.id)?.let { arrow(it, from, Ink.Combat, dotted = true) } }
        }
    }
}

private fun DrawScope.arrow(a: Rect, b: Rect, color: Color, dotted: Boolean) {
    val s = edge(a, b.center)
    val e = edge(b, a.center)
    val d = e - s
    // Bend a little so arrows don't run along rows, bowing away from the source (not across its text).
    val bow = Offset(-d.y, d.x) * 0.18f
    val c = listOf((s + e) / 2f + bow, (s + e) / 2f - bow).maxBy { (it - a.center).getDistance() }
    val line = Path().apply { moveTo(s.x, s.y); quadraticTo(c.x, c.y, e.x, e.y) }
    drawPath(line, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round,
        pathEffect = if (dotted) PathEffect.dashPathEffect(floatArrayOf(1f, 8.dp.toPx())) else null))
    val dir = (e - c).let { it / it.getDistance().coerceAtLeast(1f) }
    val back = e - dir * 12.dp.toPx()
    val side = Offset(-dir.y, dir.x) * 7.dp.toPx()
    drawPath(Path().apply { moveTo(e.x, e.y); lineTo(back.x + side.x, back.y + side.y); lineTo(back.x - side.x, back.y - side.y); close() }, color)
}

/** Where the line from [r]'s centre toward [toward] leaves [r]. */
private fun edge(r: Rect, toward: Offset): Offset {
    val d = toward - r.center
    if (d == Offset.Zero) return r.center
    val sx = if (d.x != 0f) r.width / 2 / abs(d.x) else Float.MAX_VALUE
    val sy = if (d.y != 0f) r.height / 2 / abs(d.y) else Float.MAX_VALUE
    return r.center + d * minOf(sx, sy, 1f)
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
        else -> CockpitView(g)
    }
}

/** A card in your hand: its Scryfall image when there is one, else name, cost and type. Playable cards are lit. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HandCard(gui: ComposeGuiGame, c: CardUi, dim: Boolean) {
    val pick = { act(gui) { it.selectCard(c.view, null, null) } }
    val img = Images.of(c.view)
    val border = borderOf(c)
    Box(
        Modifier.width(80.dp).aspectRatio(0.716f)
            .nav(c.view.id, onZoom = { zoom(c.view) }, onActivate = pick).alpha(if (dim) .5f else 1f)
            .border(BorderStroke(if (border == Ink.Line) 1.dp else 3.dp, border), RoundedCornerShape(5.dp))
            .clip(RoundedCornerShape(5.dp))
            .background(Ink.Raised)
            .combinedClickable(onClick = pick, onLongClick = { zoom(c.view) })
    ) {
        if (img != null) Image(img, c.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.padding(4.dp)) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(bandColor(c.band)))
            Text(c.name, fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(c.view.currentState.manaCost?.toString().orEmpty(), fontSize = 11.sp, color = Ink.Muted)
            Text(c.view.currentState.type?.toString().orEmpty(), fontSize = 10.sp, lineHeight = 11.sp, color = Ink.Muted, maxLines = 3)
            if (c.stats.isNotEmpty()) Text(c.stats, fontSize = 11.sp)
        }
    }
}

/** A card full screen: image on the left, Forge's full text on the right. Tap, B or Y closes it. */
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
