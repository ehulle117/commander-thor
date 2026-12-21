package commanderthor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.game.card.CardView
import forge.game.phase.PhaseType
import forge.game.player.PlayerView

/** The bottom screen during a game: what to do now, your hand and the other tabs, and the focused card. */
object Cockpit {
    enum class Tab(val label: String) { Hand("Hand"), Log("Log"), Graveyard("Graveyard"), Exile("Exile") }

    var tab by mutableStateOf(Tab.Hand)
    /** Whose graveyard or exile the tabs show (a player's id); null = yours. */
    var owner by mutableStateOf<Int?>(null)

    fun show(t: Tab, ownerId: Int?) { tab = t; owner = ownerId; GameSession.detail.value = null }
    fun step(by: Int) { tab = Tab.entries[(tab.ordinal + by).mod(Tab.entries.size)] }
}

private val Round = RoundedCornerShape(6.dp)

/** Forge's priority message is a status dump ("Priority: You Turn: 3 …"): say what you can do instead. */
private fun headline(b: BoardUi, message: String) = when {
    // Forge puts the spell's whole text first and the question last: keep "Card: Select target …" so it fits.
    b.mode == Mode.Targeting && message.trim().contains('\n') -> listOfNotNull(b.targetSource?.currentState?.name, message.lines().last { it.isNotBlank() }.trim()).joinToString(": ")
    // Another human is deciding (network games): say about what.
    message.startsWith("Waiting for ") -> message.removePrefix("Waiting for ").trimEnd('.', '…').let { who ->
        "Waiting for $who" + when {
            b.phase == PhaseType.COMBAT_DECLARE_ATTACKERS && b.activeName == who -> ": attackers"
            b.phase == PhaseType.COMBAT_DECLARE_BLOCKERS && b.activeName != who -> ": blockers"
            b.stack.isNotEmpty() -> ": ${b.stack.first().source?.currentState?.name ?: "the stack"}"
            else -> ""
        } + "…"
    }
    b.mode != Mode.Priority || !message.startsWith("Priority:") -> message
    b.stack.isNotEmpty() -> "Respond, or let ${b.stack.first().source?.currentState?.name ?: "the top of the stack"} resolve"
    b.myTurn && (b.phase == PhaseType.MAIN1 || b.phase == PhaseType.MAIN2) -> "Play a land or cast a spell"
    else -> "You can cast instants and use abilities"
}

private fun phaseName(p: PhaseType?) = when (p) {
    PhaseType.UNTAP -> "untap step"; PhaseType.UPKEEP -> "upkeep"; PhaseType.DRAW -> "draw step"
    PhaseType.MAIN1 -> "main phase"; PhaseType.MAIN2 -> "second main phase"
    PhaseType.END_OF_TURN -> "end step"; PhaseType.CLEANUP -> "cleanup"; null -> "turn"
    else -> "combat"
}

@Composable
fun CockpitView(gui: ComposeGuiGame) {
    val board by GameSession.board.collectAsStateWithLifecycle()
    val message by gui.prompt.collectAsStateWithLifecycle()
    val buttons by gui.buttons.collectAsStateWithLifecycle()
    val detail by GameSession.detail.collectAsStateWithLifecycle()
    val ok = { act(gui) { it.selectButtonOk() } }
    val cancel = { act(gui) { it.selectButtonCancel() } }
    NavKey(Nav.Btn.X) { if (buttons.okEnabled) ok() }
    NavKey(Nav.Btn.B) { if (detail != null) GameSession.detail.value = null else if (buttons.cancelEnabled) cancel() }
    NavKey(Nav.Btn.Start) { Nav.focusKey("quit") }
    NavKey(Nav.Btn.L2) { Cockpit.step(-1) }
    NavKey(Nav.Btn.R2) { Cockpit.step(1) }
    val b = board ?: return Text("Setting up the game…", Modifier.padding(16.dp))

    val d = detail
    if (d != null) return ZoomView(gui, d, Modifier.fillMaxSize().padding(8.dp))

    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
        val wide = maxWidth >= 480.dp // the Thor's bottom screen; a phone's side panel is narrower
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (b.gameOver) {
                    Text("Game over. ${b.winner?.let { "$it won." } ?: "Draw."}", style = MaterialTheme.typography.titleLarge)
                    NavButton("Back to deck list") { GameSession.quit() }
                }
                Text((if (b.myTurn) "Your " else "${b.activeName}'s ") + phaseName(b.phase) + " · turn ${b.turn}",
                    fontSize = 11.sp, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val notice by gui.notice.collectAsStateWithLifecycle()
                notice?.let { Text(it, color = Ink.Warn, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text(headline(b, message), fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp,
                    modifier = Modifier.heightIn(max = 78.dp).verticalScroll(rememberScrollState()))
                if (!b.gameOver) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val offline by gui.offline.collectAsStateWithLifecycle()
                    NavButton("X  ${buttons.ok}", key = "ok", enabled = buttons.okEnabled && !offline, onClick = ok)
                    NavButton("B  ${buttons.cancel}", key = "cancel", enabled = buttons.cancelEnabled && !offline, outlined = true, onClick = cancel)
                    ConfirmButton("Quit", "Tap again to quit", navKey = "quit") { GameSession.quit() }
                }
                b.me?.mana?.takeIf { it.isNotEmpty() }?.let { Text("Mana pool $it", fontSize = 12.sp, color = Chosen) }
                val rest = Modifier.weight(1f).fillMaxWidth()
                when (b.mode) {
                    Mode.Attack -> AttackRows(gui, b, rest)
                    Mode.Block -> BlockRows(gui, b, rest)
                    Mode.Targeting -> TargetList(gui, b, rest)
                    else -> Tabs(gui, b, rest)
                }
            }
            if (wide) DetailsPanel(gui, b, Modifier.width(170.dp).fillMaxHeight())
        }
    }
}

// ---------------------------------------------------------------- tabs: hand, log, graveyard, exile

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tabs(gui: ComposeGuiGame, b: BoardUi, modifier: Modifier) {
    val me = b.me
    val owner = b.players.firstOrNull { it.view.id == Cockpit.owner } ?: me
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("L2", fontSize = 10.sp, color = Ink.Faint)
            Cockpit.Tab.entries.forEach { t ->
                val on = t == Cockpit.tab
                val open = { Cockpit.show(t, if (t == Cockpit.Tab.Hand || t == Cockpit.Tab.Log) null else Cockpit.owner) }
                Text(t.label, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) Ink.Ground else Ink.Muted,
                    modifier = Modifier.background(if (on) Ink.Accent else Ink.Raised, RoundedCornerShape(12.dp))
                        .nav("tab" to t, onActivate = open).combinedClickable(onClick = open)
                        .padding(horizontal = 10.dp, vertical = 3.dp))
            }
            Text("R2", fontSize = 10.sp, color = Ink.Faint)
        }
        val body = Modifier.weight(1f).fillMaxWidth()
        when (Cockpit.tab) {
            Cockpit.Tab.Hand -> {
                val playable = b.hand.count { it.actionable }
                // Fade the rest only when Forge has said what's playable (it does when you have priority).
                val anyLit = b.mode == Mode.Priority && (playable > 0 || b.me?.permanents?.any { it.actionable } == true)
                Text("Hand · ${b.hand.size} cards" + (if (b.mode == Mode.Priority) " · $playable playable" else ""),
                    fontSize = 11.sp, color = Ink.Muted)
                Column(body.verticalScroll(rememberScrollState())) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        // Playable cards first, so they're on screen without scrolling.
                        b.hand.sortedBy { !(it.actionable || it.selectable) }.forEach { HandCard(gui, it, dim = anyLit && !it.actionable && !it.selectable) }
                    }
                }
            }
            Cockpit.Tab.Log -> LazyColumn(body) {
                items(b.log) { Text(it, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(bottom = 3.dp)) }
            }
            Cockpit.Tab.Graveyard, Cockpit.Tab.Exile -> if (owner != null) {
                val cards = if (Cockpit.tab == Cockpit.Tab.Graveyard) owner.graveyard else owner.exile
                // Left/right on the title switches player.
                val cycle = { by: Int ->
                    val i = b.players.indexOf(owner)
                    Cockpit.owner = b.players[(i + by).mod(b.players.size)].view.id
                }
                Text("◀ ${if (owner.isMe) "Your" else owner.name + "'s"} ${Cockpit.tab.label.lowercase()} · ${cards.size} ▶",
                    fontSize = 12.sp, color = Ink.Muted,
                    modifier = Modifier.nav("zone-owner", onSide = cycle) { cycle(1) }.combinedClickable { cycle(1) }.padding(2.dp))
                LazyColumn(body) {
                    items(cards) { c -> CardRow(gui, "zone" to c.id, c, note = if (gui.isActionable(c)) "Playable" else "", if (gui.isActionable(c)) Ink.Accent else Ink.Line) { act(gui) { it.selectCard(c, null, null) } } }
                }
                if (cards.isEmpty()) Text("Empty", color = Ink.Faint, fontSize = 12.sp)
            }
        }
    }
}

/** One card as a row: name, a note and power/toughness. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardRow(gui: ComposeGuiGame, key: Any, c: CardView, note: String, border: Color,
                    onSide: ((Int) -> Unit)? = null, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    val s = c.currentState
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)
        .nav(key, onZoom = { zoom(c) }, onSide = onSide, onActivate = onClick)
        .border(if (border == Ink.Line) 1.dp else 2.dp, border, Round)
        .combinedClickable(onClick = onClick, onLongClick = { zoom(c) })
        .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(s.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note.isNotEmpty()) Text(note, fontSize = 10.sp, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (s.type.isCreature) Text("${s.power}/${s.toughness}", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        trailing()
    }
}

// ---------------------------------------------------------------- details panel

/** The card the controller is on, wherever it is. */
private fun focusedCard(b: BoardUi): CardView? {
    val k = Nav.focused
    val id = when {
        k is Int -> k
        k is Pair<*, *> && k.first == "stack" -> return b.stack.firstOrNull { it.view.id == k.second }?.source
        k is Pair<*, *> && k.second is Int -> k.second as Int
        else -> return null
    }
    return b.hand.firstOrNull { it.view.id == id }?.view
        ?: b.players.asSequence().flatMap { p -> (p.permanents + p.lands + p.command).map { it.view } + p.graveyard + p.exile }
            .firstOrNull { it.id == id }
}

@Composable
private fun DetailsPanel(gui: ComposeGuiGame, b: BoardUi, modifier: Modifier) {
    val c = focusedCard(b)
    Column(modifier.background(Ink.Surface, Round).padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Focused card", fontSize = 10.sp, color = Ink.Faint)
        if (c == null) {
            Text("Move onto a card with the D-pad to read it here. Y (or long-press) shows it full screen.", fontSize = 12.sp, color = Ink.Muted)
            return@Column
        }
        val s = c.currentState
        Images.of(c)?.let { Image(it, s.name, Modifier.fillMaxWidth().aspectRatio(0.716f).clip(RoundedCornerShape(6.dp))) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (s.type.isCreature) Text("${s.power}/${s.toughness}", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        Text(listOf(s.manaCost?.toString().orEmpty(), Board.typeLine(c)).filter { it.isNotEmpty() }.joinToString(" · "),
            fontSize = 10.sp, color = Ink.Muted, maxLines = 2)
        Text(Board.rules(gui, c), fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()))
        Text("A use · Y full screen", fontSize = 10.sp, color = Ink.Faint)
    }
}

// ---------------------------------------------------------------- targeting

/** Every legal target, by player, so you can pick from here as well as on the table. */
@Composable
private fun TargetList(gui: ComposeGuiGame, b: BoardUi, modifier: Modifier) {
    val players = b.players.filter { it.selectable || it.chosen }
    val cards = b.players.map { p -> p to (p.command + p.permanents + p.lands).filter { it.selectable || it.chosen } }.filter { it.second.isNotEmpty() }
    val stack = b.stack.filter { it.selectable }
    val n = players.size + cards.sumOf { it.second.size } + stack.size
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("$n legal target${if (n == 1) "" else "s"} · pick here or on the table", fontSize = 11.sp, color = Ink.Muted)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (players.isNotEmpty()) {
                Text("Players", fontSize = 10.sp, color = Ink.Faint)
                players.forEach { p -> PlayerRow(gui, p) }
            }
            cards.forEach { (p, list) ->
                Text(if (p.isMe) "Yours" else p.name, fontSize = 10.sp, color = Ink.Faint, modifier = Modifier.padding(top = 4.dp))
                list.forEach { c ->
                    CardRow(gui, "t" to c.view.id, c.view, listOfNotNull("tapped".takeIf { c.tapped }, "picked".takeIf { c.chosen }).joinToString(" · "),
                        if (c.chosen) Chosen else Selectable) { act(gui) { it.selectCard(c.view, null, null) } }
                }
            }
            if (stack.isNotEmpty()) Text("On the stack", fontSize = 10.sp, color = Ink.Faint, modifier = Modifier.padding(top = 4.dp))
            stack.forEach { s ->
                NavButton(s.text.take(60), key = "ts" to s.view.id, outlined = true) { act(gui) { it.selectStackItem(s.view) } }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerRow(gui: ComposeGuiGame, p: PlayerUi) {
    val pick = { act(gui) { it.selectPlayer(p.view, null) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).nav("tp" to p.view.id, onActivate = pick)
        .border(2.dp, if (p.chosen) Chosen else Selectable, Round).combinedClickable(onClick = pick)
        .padding(horizontal = 8.dp, vertical = 5.dp)) {
        Text(if (p.isMe) "You" else p.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text("${p.life} life", fontSize = 12.sp, color = Ink.Muted)
    }
}

// ---------------------------------------------------------------- combat

/**
 * Runs combat picks, then has Forge refresh its combat view: during declaration it doesn't
 * (its desktop UI follows separate events instead), so arrows and rows would show the old state.
 */
private fun combatAct(gui: ComposeGuiGame, picks: (forge.interfaces.IGameController) -> Unit) = act(gui, picks) // the host refreshes the combat view (CtMatch)

/**
 * Declare attackers: one row per creature that could attack. A toggles it; left/right picks whom it
 * attacks. Forge's own input does the work: picking a player sets the defender, then picking the
 * creature declares (or undeclares) it, as clicks would in Forge's desktop UI.
 */
@Composable
private fun AttackRows(gui: ComposeGuiGame, b: BoardUi, modifier: Modifier) {
    val me = b.me ?: return
    val opponents = b.players.filter { !it.isMe && !it.lost }
    if (opponents.isEmpty()) return
    val creatures = me.permanents.filter { it.isCreature && (!it.tapped || it.attacking) }
    var planned by remember { mutableStateOf(mapOf<Int, Int>()) } // creature -> player it will attack
    var last by remember { mutableStateOf(opponents.first().view.id) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Your creatures · A attack or not · ◀ ▶ whom", fontSize = 11.sp, color = Ink.Muted)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            creatures.forEach { c ->
                val attack = b.combat.firstOrNull { it.attacker.id == c.view.id }
                val defender = attack?.defender
                val target = opponents.firstOrNull { it.view.id == ((defender as? PlayerView)?.id ?: planned[c.view.id] ?: last) } ?: opponents.first()
                val toggle = {
                    combatAct(gui) {
                        if (defender is CardView) it.selectCard(defender, null, null) else it.selectPlayer(target.view, null)
                        it.selectCard(c.view, null, null)
                    }
                }
                val side = { by: Int ->
                    val next = opponents[(opponents.indexOf(target) + by).mod(opponents.size)]
                    planned = planned + (c.view.id to next.view.id)
                    last = next.view.id
                    if (attack != null) combatAct(gui) { it.selectPlayer(next.view, null); it.selectCard(c.view, null, null) }
                }
                CardRow(gui, "a" to c.view.id, c.view, if (c.sick) "Summoning sick" else "",
                    if (attack != null) Ink.Combat else Ink.Line, onSide = side, trailing = {
                        Text("◀ ${defender?.name ?: target.name} ▶", fontSize = 12.sp, maxLines = 1,
                            color = if (attack != null) Ink.Combat else Ink.Faint)
                    }, onClick = toggle)
            }
            if (creatures.isEmpty()) Text("No untapped creatures.", fontSize = 12.sp, color = Ink.Faint)
        }
        Text("If they don't block", fontSize = 11.sp, color = Ink.Muted)
        opponents.forEach { o ->
            val hits = b.combat.filter { (it.defender as? PlayerView)?.id == o.view.id }
            val damage = hits.sumOf { it.attacker.currentState.power.coerceAtLeast(0) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(o.name, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (damage > 0) "${o.life} → ${o.life - damage}" else "${o.life} · not attacked", fontFamily = Display,
                    fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = if (damage > 0) Ink.Combat else Ink.Faint)
            }
        }
    }
}

/** Declare blockers: one row per untapped creature you have. A blocks or stops blocking; left/right picks which attacker. */
@Composable
private fun BlockRows(gui: ComposeGuiGame, b: BoardUi, modifier: Modifier) {
    val me = b.me ?: return
    val attackers = b.combat.filter { (it.defender as? PlayerView)?.id == me.view.id || (it.defender as? CardView)?.controller?.id == me.view.id }
        .ifEmpty { b.combat }
    if (attackers.isEmpty()) return
    val creatures = me.permanents.filter { it.isCreature && !it.tapped }
    var planned by remember { mutableStateOf(mapOf<Int, Int>()) } // blocker -> attacker it will block
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Attacking you: " + attackers.joinToString { a -> a.attacker.currentState.let { "${it.name} ${it.power}/${it.toughness}" } },
            fontSize = 11.sp, color = Ink.Combat, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Your creatures · A block or not · ◀ ▶ which attacker", fontSize = 11.sp, color = Ink.Muted)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            creatures.forEach { c ->
                val blocking = attackers.firstOrNull { a -> a.blockers.any { it.id == c.view.id } }
                val target = blocking ?: attackers.firstOrNull { it.attacker.id == planned[c.view.id] } ?: attackers.first()
                val toggle = { combatAct(gui) { it.selectCard(target.attacker, null, null); it.selectCard(c.view, null, null) } }
                val side = { by: Int ->
                    val next = attackers[(attackers.indexOf(target) + by).mod(attackers.size)]
                    planned = planned + (c.view.id to next.attacker.id)
                    if (blocking != null && next != blocking) combatAct(gui) {
                        it.selectCard(blocking.attacker, null, null); it.selectCard(c.view, null, null) // stop blocking that one
                        it.selectCard(next.attacker, null, null); it.selectCard(c.view, null, null)     // block the next
                    }
                }
                CardRow(gui, "k" to c.view.id, c.view, if (blocking != null) "Blocking" else "",
                    if (blocking != null) Ink.Combat else Ink.Line, onSide = side, trailing = {
                        Text("◀ ${target.attacker.currentState.name} ▶", fontSize = 12.sp, maxLines = 1,
                            color = if (blocking != null) Ink.Combat else Ink.Faint)
                    }, onClick = toggle)
            }
            if (creatures.isEmpty()) Text("No untapped creatures to block with.", fontSize = 12.sp, color = Ink.Faint)
        }
    }
}
