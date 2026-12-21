package commanderthor

import forge.card.MagicColor
import forge.game.GameEntityView
import forge.game.card.CardView
import forge.game.phase.PhaseType
import forge.game.player.PlayerView
import forge.game.spellability.SpellAbility
import forge.game.spellability.StackItemView
import forge.gamemodes.match.input.InputAttack
import forge.gamemodes.match.input.InputBlock
import forge.gamemodes.match.input.InputPassPriority
import forge.gamemodes.match.input.InputPayMana
import forge.gamemodes.match.input.InputSelectTargets
import forge.gui.card.CardDetailUtil
import forge.player.PlayerControllerHuman
import kotlinx.coroutines.delay

/**
 * An immutable copy of what the UI shows, read from Forge's live views on the main thread.
 * Forge's game thread changes those views while we read them, so a read can fail; [read] retries.
 */
data class CardUi(
    val view: CardView, val name: String, val count: Int, val tapped: Boolean,
    /** Power/toughness or loyalty, for the badge. */
    val pt: String,
    /** Counters and damage. */
    val extra: String,
    val isLand: Boolean, val isCreature: Boolean, val selectable: Boolean, val chosen: Boolean,
    val attacking: Boolean, val sick: Boolean,
    /** Forge says you can play or activate it now. */
    val actionable: Boolean,
    /** Colour identity band: W U B R G, M (multicolour), C (colourless), L (land). */
    val band: Char,
) {
    val stats get() = listOf(pt, extra).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Your commander: [tax] is the extra cost now ({2} per earlier cast from the command zone). */
data class CommanderUi(val card: CardUi, val tax: Int)

data class PlayerUi(
    val view: PlayerView, val name: String, val life: Int, val counters: String, val isMe: Boolean, val isActive: Boolean,
    val lost: Boolean, val hand: Int, val library: Int, val graveyard: List<CardView>, val exile: List<CardView>,
    val command: List<CardUi>, val permanents: List<CardUi>, val lands: List<CardUi>,
    val commanders: List<CommanderUi>,
    /** Commander damage this player has taken, as "3 from Ghired". */
    val damageTaken: List<String>,
    val mana: String, val selectable: Boolean, val chosen: Boolean,
) {
    val untapped get() = lands.filter { !it.tapped }.sumOf { it.count }
    val landCount get() = lands.sumOf { it.count }
}

data class StackUi(val view: StackItemView, val text: String, val selectable: Boolean, val source: CardView?,
                   val targetCards: List<CardView>, val targetPlayers: List<PlayerView>)

/** One attacker: whom it attacks (a player or a planeswalker/battle) and who blocks it. */
data class AttackUi(val attacker: CardView, val defender: GameEntityView?, val blockers: List<CardView>)

/** What Forge is waiting for from you. */
enum class Mode { Waiting, Priority, Targeting, Attack, Block, Pay, Other }

data class BoardUi(
    val players: List<PlayerUi>, val hand: List<CardUi>, val stack: List<StackUi>,
    val turn: Int, val phase: PhaseType?, val activeName: String, val myTurn: Boolean,
    val log: List<String>, val gameOver: Boolean, val winner: String?,
    val mode: Mode, val combat: List<AttackUi>,
    /** While choosing targets: the card the spell or ability comes from. */
    val targetSource: CardView?,
) {
    val me get() = players.firstOrNull()
    fun defenderOf(c: CardView) = combat.firstOrNull { it.attacker == c }?.defender
}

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
            val command = p.command?.toList().orEmpty().filter { !it.isImmutable || it.isEmblem } // effects like "X's Adventure" are bookkeeping, emblems are real
            PlayerUi(
                view = p, name = p.name, life = p.life, counters = p.counters?.entrySet()?.joinToString(" ") { "${it.count} ${it.element}" }.orEmpty(), isMe = p == me,
                isActive = p == game.playerTurn, lost = p.hasLost,
                hand = p.hand?.size ?: 0, library = p.library?.size ?: 0,
                graveyard = p.graveyard?.toList().orEmpty(), exile = p.exile?.toList().orEmpty(),
                command = command.map { card(gui, it) },
                permanents = battlefield.filter { !it.isLand },
                lands = group(battlefield.filter { it.isLand }),
                commanders = p.commanders.orEmpty().map { CommanderUi(card(gui, it), 2 * p.getCommanderCast(it)) },
                damageTaken = all.flatMap { o -> o.commanders.orEmpty().mapNotNull { c ->
                    p.getCommanderDamage(c).takeIf { it > 0 }?.let { "$it from ${c.currentState.name}" } } },
                mana = mana(p), selectable = gui.isSelectable(p), chosen = gui.isHighlighted(p),
            )
        }
        val input = (gui.gameController as? PlayerControllerHuman)?.inputQueue?.input
        val mode = when (input) {
            null -> Mode.Waiting
            is InputPassPriority -> Mode.Priority
            is InputSelectTargets -> Mode.Targeting
            is InputAttack -> Mode.Attack
            is InputBlock -> Mode.Block
            is InputPayMana -> Mode.Pay
            else -> Mode.Other
        }
        // Forge doesn't refresh the combat view while blocks are being declared: read them from the engine then.
        val declared = if (input !is InputBlock) emptyMap() else runCatching {
            (gui.gameController as PlayerControllerHuman).game.combat?.let { c -> c.attackers.associate { it.id to c.getBlockers(it).map(CardView::get) } }
        }.getOrNull().orEmpty()
        val combat = game.combat?.let { cv ->
            cv.attackers.map { a -> AttackUi(a, cv.getDefender(a), declared[a.id] ?: cv.getBlockers(a)?.toList().orEmpty()) }
        }.orEmpty()
        return BoardUi(
            players = players,
            hand = me?.hand?.toList().orEmpty().map { card(gui, it) },
            stack = game.stack?.toList().orEmpty().map {
                StackUi(it, it.text ?: it.toString(), gui.isSelectable(it), it.sourceCard,
                    it.targetCards?.toList().orEmpty(), it.targetPlayers?.toList().orEmpty())
            },
            turn = GameSession.turn() ?: game.turn, // the view's turn misses a resumed game's restored turn until the next one
            phase = game.phase, activeName = game.playerTurn?.name.orEmpty(), myTurn = game.playerTurn == me,
            log = game.gameLog?.getLogEntries(null).orEmpty().take(40).map { it.message() },
            gameOver = game.isGameOver,
            winner = if (game.isGameOver) game.winningPlayerName else null,
            mode = mode, combat = combat,
            targetSource = (input as? InputSelectTargets)?.let(::targetSource),
        )
    }

    /** The card a targeting spell/ability comes from (InputSelectTargets keeps it private). */
    private fun targetSource(i: InputSelectTargets): CardView? = runCatching {
        val f = InputSelectTargets::class.java.getDeclaredField("sa").apply { isAccessible = true }
        (f.get(i) as SpellAbility).hostCard?.view
    }.getOrNull()

    private fun card(gui: ComposeGuiGame, c: CardView): CardUi {
        val s = c.currentState
        val pt = when {
            s.type.isCreature -> "${s.power}/${s.toughness}"
            s.type.isPlaneswalker -> "${s.loyalty}"
            else -> ""
        }
        val extra = buildList {
            c.counters?.entrySet()?.forEach { add("${it.count} ${it.element}") }
            if (c.damage > 0) add("${c.damage} dmg")
        }.joinToString(" · ")
        return CardUi(c, s.name.ifEmpty { "Face-down card" }, 1, c.isTapped, pt, extra, s.type.isLand, s.type.isCreature,
            gui.isSelectable(c), gui.isHighlighted(c), c.isAttacking, c.isSick && s.type.isCreature,
            gui.isActionable(c), band(c))
    }

    private fun band(c: CardView): Char {
        val s = c.currentState
        val colors = s.colors
        return when {
            s.type.isLand -> 'L'
            colors == null || colors.isColorless -> 'C'
            colors.isMulticolor -> 'M'
            colors.hasWhite() -> 'W'
            colors.hasBlue() -> 'U'
            colors.hasBlack() -> 'B'
            colors.hasRed() -> 'R'
            else -> 'G'
        }
    }

    /** Identical plain lands shown once with a count: "Forest ×5". */
    private fun group(lands: List<CardUi>): List<CardUi> =
        lands.groupBy { if (it.stats.isEmpty()) listOf(it.name, it.tapped, it.selectable, it.chosen, it.actionable) else it.view }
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

    /** Rules text only, for the details panel (name, cost and type are shown separately). */
    fun rules(gui: ComposeGuiGame?, c: CardView): String = try {
        CardDetailUtil.composeCardText(c.currentState, gui?.gameView, true).replace(Regex("<[^>]+>"), "").trim()
    } catch (e: RuntimeException) { "" }

    fun typeLine(c: CardView): String = try { CardDetailUtil.formatCardType(c.currentState, true) } catch (e: RuntimeException) { "" }
}
