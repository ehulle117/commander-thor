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
        SaveGame.delete()
        launch(listOf(myDeck) + opponents.map { it ?: pool.next() }, null)
    }

    /** The engine's turn number (an int read; the view lags behind after a resume). */
    fun turn(): Int? = match?.game?.phaseHandler?.turn

    /** Continues the saved game, if it can still be read. */
    fun resume() {
        val saved = SaveGame.read() ?: return SaveGame.delete()
        launch(saved.decks, saved)
    }

    private fun launch(decks: List<DeckRef>, saved: SaveGame.Saved?) {
        Lobby.go(LobbyScreen.Setup) // where you land after the game
        Settings.toForge()
        val gui = ComposeGuiGame()
        attach(gui) { match?.game?.let { g -> if (g.isGameOver) SaveGame.delete() else SaveGame.maybeSave(g, gui, decks) } }
        // Off the main thread: loading 4 decks and setting up the game takes a moment.
        Thread {
            val players = decks.mapIndexed { i, ref ->
                RegisteredPlayer.forCommander(Decks.load(ref)).apply {
                    setPlayer(if (i == 0) GamePlayerUtil.getGuiPlayer() else GamePlayerUtil.createAiPlayer(ref.shortName, i))
                }
            }
            // A resumed game is a Forge "puzzle" (no coin toss or mulligans) with Commander rules on top:
            // Commander's rules follow the applied variant, not the game type.
            val rules = GameRules(if (saved != null) GameType.Puzzle else GameType.Commander).apply {
                gamesPerMatch = 1 // Forge's default is best of 3
                setWarnAboutAICards(false) // skip the "AI can't play these cards well" list at every start
            }
            match = HostedMatch().apply {
                if (saved != null) setStartGameHook { saved.apply(game) }
                startMatch(rules, EnumSet.of(GameType.Commander), players, players[0], gui)
            }
        }.start()
    }

    /** Shows [gui]'s game on both screens; [after] runs after each board refresh (single-player saves there). */
    fun attach(gui: ComposeGuiGame, after: () -> Unit = {}) {
        boardJob?.cancel()
        _gui.value = gui
        _board.value = null
        @OptIn(FlowPreview::class)
        boardJob = scope.launch {
            gui.version.sample(60).onStart { emit(0) }.collect {
                Board.read(gui)?.let { _board.value = it }
                after()
            }
        }
    }

    /** Leaves the game. An unfinished game is stopped so the AI stops using the CPU. */
    fun quit() {
        SaveGame.delete() // quitting gives the game up; closing the app keeps it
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
