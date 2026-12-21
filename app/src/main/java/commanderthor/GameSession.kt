package commanderthor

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

    /** You play [myDeck]; each null opponent seat gets a random precon not already at the table. */
    fun start(myDeck: DeckRef, opponents: List<DeckRef?> = listOf(null, null, null)) {
        val pool = (Decks.precons - opponents.filterNotNull().toSet() - myDeck).shuffled().iterator()
        val opponentDecks = opponents.map { it ?: pool.next() }
        Lobby.go(LobbyScreen.Setup) // where you land after the game
        val gui = ComposeGuiGame()
        _gui.value = gui
        _board.value = null
        @OptIn(FlowPreview::class)
        boardJob = scope.launch {
            gui.version.sample(60).onStart { emit(0) }.collect { Board.read(gui)?.let { _board.value = it } }
        }
        // Off the main thread: loading 4 decks and setting up the game takes a moment.
        Thread {
            val players = (listOf(myDeck) + opponentDecks).mapIndexed { i, ref ->
                RegisteredPlayer.forCommander(Decks.load(ref)).apply {
                    setPlayer(if (i == 0) GamePlayerUtil.getGuiPlayer() else GamePlayerUtil.createAiPlayer(ref.shortName, i))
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
