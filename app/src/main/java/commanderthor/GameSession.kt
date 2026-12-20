package commanderthor

import forge.deck.io.DeckSerializer
import forge.game.card.CardView
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import forge.game.GameEndReason
import forge.game.GameRules
import forge.game.GameType
import forge.game.player.RegisteredPlayer
import forge.gamemodes.match.HostedMatch
import forge.player.GamePlayerUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.EnumSet

/** Starts and ends the one game in progress: you against 3 AI precons. */
object GameSession {
    private val _gui = MutableStateFlow<ComposeGuiGame?>(null)
    /** The running game's GUI, or null on the deck-picking screen. */
    val gui: StateFlow<ComposeGuiGame?> = _gui
    private var match: HostedMatch? = null

    private val _board = MutableStateFlow<BoardUi?>(null)
    /** What both screens draw, refreshed at most every 60 ms while Forge reports changes. */
    val board: StateFlow<BoardUi?> = _board
    private val scope = MainScope()
    private var boardJob: Job? = null

    /** The card whose details are shown on the bottom screen (long-press a card). */
    val detail = MutableStateFlow<CardView?>(null)

    private val preconDir get() = File(ForgeEngine.dataDir, "res/quest/commanderprecons")

    /** Precon file names, sorted for display. */
    val precons: List<String> by lazy { preconDir.list()?.filter { it.endsWith(".dck") }?.sorted().orEmpty() }

    /** "Ahoy Mateys [LCC] [2023].dck" -> "Ahoy Mateys (LCC 2023)" */
    fun displayName(file: String): String {
        val m = Regex("""^(.*?) \[(\w+)] \[(\d{4})]\.dck$""").find(file) ?: return file.removeSuffix(".dck")
        val (name, set, year) = m.destructured
        return "$name ($set $year)"
    }

    fun start(myDeck: String, opponentDecks: List<String> = (precons - myDeck).shuffled().take(3)) {
        val gui = ComposeGuiGame()
        _gui.value = gui
        _board.value = null
        @OptIn(FlowPreview::class)
        boardJob = scope.launch {
            gui.version.sample(60).onStart { emit(0) }.collect { Board.read(gui)?.let { _board.value = it } }
        }
        // Off the main thread: loading 4 decks and setting up the game takes a moment.
        Thread {
            val players = (listOf(myDeck) + opponentDecks).mapIndexed { i, file ->
                val deck = DeckSerializer.fromFile(File(preconDir, file)) ?: error("Can't read deck $file")
                RegisteredPlayer.forCommander(deck).apply {
                    setPlayer(if (i == 0) GamePlayerUtil.getGuiPlayer()
                              else GamePlayerUtil.createAiPlayer(displayName(file).substringBefore(" ("), i))
                }
            }
            val rules = GameRules(GameType.Commander).apply {
                gamesPerMatch = 1 // Forge's default is best of 3
                setWarnAboutAICards(false) // skip the "AI can't play these cards well" list at every start
            }
            match = HostedMatch().apply { startMatch(rules, EnumSet.of(GameType.Commander), players, players[0], gui) }
        }.start()
    }

    /** Leaves the game. An unfinished game is stopped so the AI stops using the CPU. */
    fun quit() {
        match?.game?.let { if (!it.isGameOver) it.setGameOver(GameEndReason.Draw) }
        Prompts.cancel()
        match?.endCurrentGame()
        match = null
        boardJob?.cancel()
        _board.value = null
        detail.value = null
        _gui.value = null
    }
}
