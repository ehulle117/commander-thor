package commanderthor

import forge.card.MagicColor
import forge.game.card.CardView
import forge.game.player.PlayerView
import forge.game.spellability.StackItemView
import forge.gui.card.CardDetailUtil
import kotlinx.coroutines.delay

/**
 * An immutable copy of what the UI shows, read from Forge's live views on the main thread.
 * Forge's game thread changes those views while we read them, so a read can fail; [read] retries.
 */
data class CardUi(
    val view: CardView, val name: String, val count: Int, val tapped: Boolean, val stats: String,
    val isLand: Boolean, val selectable: Boolean, val chosen: Boolean, val attacking: Boolean, val sick: Boolean,
)

data class PlayerUi(
    val view: PlayerView, val name: String, val life: Int, val counters: String, val isMe: Boolean, val isActive: Boolean,
    val lost: Boolean, val hand: Int, val library: Int, val graveyard: List<CardView>, val exile: List<CardView>,
    val command: List<CardUi>, val permanents: List<CardUi>, val lands: List<CardUi>,
    val commanderInfo: List<String>, val mana: String, val selectable: Boolean, val chosen: Boolean,
)

data class StackUi(val view: StackItemView, val text: String, val selectable: Boolean)

data class BoardUi(
    val players: List<PlayerUi>, val hand: List<CardUi>, val stack: List<StackUi>,
    val turn: Int, val phase: String, val log: List<String>, val gameOver: Boolean, val winner: String?,
)

object Board {
    suspend fun read(gui: ComposeGuiGame): BoardUi? {
        repeat(5) {
            try {
                return snapshot(gui)
            } catch (e: RuntimeException) { // e.g. ConcurrentModificationException mid-update
                delay(20)
            }
        }
        return null
    }

    private fun snapshot(gui: ComposeGuiGame): BoardUi? {
        val game = gui.gameView ?: return null
        val me = gui.localPlayers.firstOrNull()
        val all = game.players.toList()
        // You first, then the others in turn order after you.
        val seat = all.indexOf(me).coerceAtLeast(0)
        val players = (all.drop(seat) + all.take(seat)).map { p ->
            val battlefield = p.battlefield?.toList().orEmpty().map { card(gui, it) }
            PlayerUi(
                view = p, name = p.name, life = p.life, counters = p.counters?.entrySet()?.joinToString(" ") { "${it.count} ${it.element}" }.orEmpty(), isMe = p == me,
                isActive = p == game.playerTurn, lost = p.hasLost,
                hand = p.hand?.size ?: 0, library = p.library?.size ?: 0,
                graveyard = p.graveyard?.toList().orEmpty(), exile = p.exile?.toList().orEmpty(),
                command = p.command?.toList().orEmpty().map { card(gui, it) },
                permanents = battlefield.filter { !it.isLand },
                lands = group(battlefield.filter { it.isLand }),
                commanderInfo = p.playerCommanderInfo.drop(1), // first line is a "Commanders:" header
                mana = mana(p), selectable = gui.isSelectable(p), chosen = gui.isHighlighted(p),
            )
        }
        return BoardUi(
            players = players,
            hand = me?.hand?.toList().orEmpty().map { card(gui, it) },
            stack = game.stack?.toList().orEmpty().map { StackUi(it, it.text ?: it.toString(), gui.isSelectable(it)) },
            turn = GameSession.turn() ?: game.turn, // the view's turn misses a resumed game's restored turn until the next one
            phase = game.phase?.let { "${game.playerTurn?.name}: $it" } ?: "",
            log = game.gameLog?.getLogEntries(null).orEmpty().take(15).map { it.message() },
            gameOver = game.isGameOver,
            winner = if (game.isGameOver) game.winningPlayerName else null,
        )
    }

    private fun card(gui: ComposeGuiGame, c: CardView): CardUi {
        val s = c.currentState
        val stats = buildList {
            if (s.type.isCreature) add("${s.power}/${s.toughness}")
            if (s.type.isPlaneswalker) add("L${s.loyalty}")
            c.counters?.entrySet()?.forEach { add("${it.count} ${it.element}") }
            if (c.damage > 0) add("${c.damage} dmg")
        }.joinToString(" · ")
        return CardUi(c, s.name.ifEmpty { "Face-down card" }, 1, c.isTapped, stats, s.type.isLand,
            gui.isSelectable(c), gui.isHighlighted(c), c.isAttacking, c.isSick && s.type.isCreature)
    }

    /** Identical plain lands shown once with a count: "Forest ×5". */
    private fun group(lands: List<CardUi>): List<CardUi> =
        lands.groupBy { if (it.stats.isEmpty()) listOf(it.name, it.tapped, it.selectable, it.chosen) else it.view }
            .values.map { it.first().copy(count = it.size) }

    private fun mana(p: PlayerView): String =
        listOf(MagicColor.WHITE to "W", MagicColor.BLUE to "U", MagicColor.BLACK to "B", MagicColor.RED to "R",
            MagicColor.GREEN to "G", MagicColor.COLORLESS to "C")
            .mapNotNull { (color, sym) -> p.getMana(color).takeIf { it > 0 }?.let { "$it$sym" } }.joinToString(" ")

    /** Type line + rules text, as Forge's own UIs show it. */
    fun details(gui: ComposeGuiGame?, c: CardView): String = try {
        val s = c.currentState
        buildString {
            append(s.name).append("  ").append(s.manaCost?.toString().orEmpty()).append('\n')
            append(CardDetailUtil.formatCardType(s, true)).append('\n')
            if (s.type.isCreature) append("${s.power}/${s.toughness}\n")
            append(CardDetailUtil.composeCardText(s, gui?.gameView, true).replace(Regex("<[^>]+>"), ""))
        }
    } catch (e: RuntimeException) {
        c.toString()
    }
}
