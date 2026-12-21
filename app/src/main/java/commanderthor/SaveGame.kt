package commanderthor

import android.util.Log
import forge.game.Game
import forge.game.GameEndReason
import forge.game.GameState
import forge.game.player.Player
import forge.game.player.PlayerView
import forge.gamemodes.match.input.InputPassPriority
import forge.player.PlayerControllerHuman
import java.io.File

/**
 * The game in progress, saved whenever you have priority with an empty stack (your main phases)
 * and resumed from the lobby. Forge can't serialize a game, so this is its board dump
 * ([GameState], the format of its puzzles) plus what that leaves out: commander tax and
 * commander damage. Lost: AI memory, "until end of turn" effects, delayed triggers, and
 * anything that happened after your last main phase. Players already out aren't brought back.
 */
object SaveGame {
    private lateinit var file: File

    /** Why the last resume failed, shown in the lobby. */
    val problem = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun init(dir: File) { file = File(dir, "saved-game.txt") }

    /** What the lobby shows, or null when there's no saved game. */
    data class Summary(val turn: Int, val decks: List<DeckRef>)

    fun summary(): Summary? = read()?.let { Summary(it.turn, it.decks) }

    fun delete() { file.delete() }

    /**
     * Saves if the human is waiting for priority with an empty stack: the game thread is then
     * blocked on that input, so reading the game from here is safe.
     */
    fun maybeSave(game: Game, gui: ComposeGuiGame, decks: List<DeckRef>) {
        val human = gui.gameController as? PlayerControllerHuman ?: return
        if (game.isGameOver || !game.stack.isEmpty || human.inputQueue.input !is InputPassPriority) return
        try {
            val state = GameState().apply { initFromGame(game) }
            val players = game.players
            val sb = StringBuilder()
            players.forEach { sb.append("deck=").append(decks[game.registeredPlayers.indexOf(it)].file.path).append('\n') }
            players.forEachIndexed { i, p ->
                p.commanders.forEach { c ->
                    val n = p.getCommanderCast(c)
                    if (n > 0) sb.append("cast=$i|$n|${c.name}\n")
                }
                p.commanderDamage.forEach { (c, dmg) ->
                    val owner = players.indexOf(c.owner)
                    if (owner >= 0 && dmg > 0) sb.append("cmddamage=$i|$owner|$dmg|${c.name}\n")
                }
            }
            sb.append("[state]\n").append(state.toString())
            File(file.path + ".part").apply { writeText(sb.toString()); renameTo(file) }
        } catch (e: Exception) {
            Log.w("CT", "save failed: $e") // keep the previous save
        }
    }

    class Saved(val decks: List<DeckRef>, val turn: Int, private val extras: List<String>, private val state: List<String>) {
        /** Puts the saved board into [game]; Forge calls this on its game thread as the first turn starts. */
        fun apply(game: Game) {
            try {
                // Forge restores a manifested/cloaked card with no card state and crashes drawing it (forge-2.0.16),
                // so those come back as plain face-down cards: they can't be turned up for their mana cost.
                val lines = state.map { it.replace("|FaceDown:Manifested", "|FaceDown").replace("|FaceDown:Cloaked", "|FaceDown") }
                GameState().apply { parse(lines) }.applyToGame(game)
            } catch (e: Exception) { // a half-restored board isn't worth playing on
                Log.w("CT", "resume failed", e)
                problem.value = "The saved game couldn't be restored (${e.javaClass.simpleName}), so it was dropped."
                delete()
                game.setGameOver(GameEndReason.Draw)
                return
            }
            val players = game.players
            for (line in extras) {
                val (key, value) = line.split('=', limit = 2)
                val f = value.split('|')
                when (key) {
                    "cast" -> players[f[0].toInt()].let { p -> p.commanders.find { it.name == f[2] }?.let { c -> repeat(f[1].toInt()) { p.incCommanderCast(c) } } }
                    "cmddamage" -> players[f[0].toInt()].let { victim ->
                        players[f[1].toInt()].commanders.find { it.name == f[3] }?.let { victim.addCommanderDamage(it, f[2].toInt()) }
                        // The engine counts it toward 21 now; the view's updater is package-private.
                        runCatching {
                            PlayerView::class.java.getDeclaredMethod("updateCommanderDamage", Player::class.java)
                                .apply { isAccessible = true }.invoke(victim.view, victim)
                        }
                    }
                }
            }
        }
    }

    fun read(): Saved? = try {
        if (!file.exists()) null else {
            val lines = file.readLines()
            val split = lines.indexOf("[state]")
            val head = lines.take(split)
            val decks = head.filter { it.startsWith("deck=") }.map { path ->
                File(path.removePrefix("deck=")).let { f -> (Decks.precons + Decks.mine.value).find { it.file == f } ?: error("deck gone: $f") }
            }
            val state = lines.drop(split + 1)
            val turn = state.firstOrNull { it.startsWith("turn=") }?.removePrefix("turn=")?.toInt() ?: 1
            Saved(decks, turn, head.filter { !it.startsWith("deck=") }, state)
        }
    } catch (e: Exception) {
        Log.w("CT", "saved game unreadable: $e"); null
    }
}
