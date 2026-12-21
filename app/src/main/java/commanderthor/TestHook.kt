package commanderthor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log

/**
 * Lets a developer drive a game from a computer, for testing without touching the device:
 *   adb shell am broadcast -a commanderthor.TEST --es c "card:Island"
 * Commands: start:<deck>, ok, cancel, card:<name>, player:<name>, answer:<n,n,...|null>, text:<s>, state, nav (controller focus), resume, saved,
 * import:<decklist with \\n between lines> (saves it as "Test import"), check (legality of every deck).
 * Prompts and board state are written to logcat under the tag "CT".
 * Only the adb shell (and the system) can send it: the receiver requires android.permission.DUMP.
 */
object TestHook : BroadcastReceiver() {
    const val TAG = "CT"

    fun register(context: Context) {
        context.applicationContext.registerReceiver(this, IntentFilter("commanderthor.TEST"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("c") ?: return
        val arg = cmd.substringAfter(':', "")
        val gui = GameSession.gui.value
        val board = GameSession.board.value
        Log.i(TAG, "> $cmd")
        when (cmd.substringBefore(':')) {
            // Phase 7 spike: host:<my deck>, netstart, join:<host:port>|<my deck> (off the main thread: they block on the network)
            "host" -> Decks.all().firstOrNull { it.name.contains(arg, ignoreCase = true) }?.let { d -> Thread { Net.host(d) }.start() }
            "netstart" -> Thread { Net.start() }.start()
            // Forge's board-state format, lines separated by "~" (e.g. activeplayer=p1~activephase=MAIN1~p0life=3); cards within a line by ";"
            "setboard" -> GameSession.game()?.let { g -> forge.game.GameState().apply { parse(arg.split("~")) }.applyToGame(g) }
            "netlog" -> forge.gamemodes.net.NetworkLogConfig.getLogDirectory().walk().filter { it.isFile }.maxByOrNull { it.lastModified() }
                ?.readLines()?.takeLast(arg.toIntOrNull() ?: 40)?.forEach { Log.i(TAG, "NETLOG $it") }
            "threads" -> Thread.getAllStackTraces().filter { (t, st) -> st.any { it.className.startsWith("forge") } }.forEach { (t, st) ->
                Log.i(TAG, "THREAD ${t.name} ${t.state}\n" + st.take(25).joinToString("\n") { "    at $it" }) }
            "join" -> Decks.all().firstOrNull { it.name.contains(arg.substringAfter('|'), ignoreCase = true) }?.let { d -> Thread { Net.join(arg.substringBefore('|'), d) }.start() }
            "start" -> Decks.all().firstOrNull { it.name.contains(arg, ignoreCase = true) }?.let { GameSession.start(it) }
            "import" -> { // lines separated by "\\n"; logs the report and saves the deck as "Test import"
                val r = Decks.import(arg.replace("\\n", "\n"), "Test import")
                Log.i(TAG, "IMPORT cards=${r.cards} commanders=${r.deck.commanders.map { it.name }} notFound=${r.notFound} " +
                    "notes=${r.notes} choices=${r.commanderChoices.map { it.name }} problem=${r.problem}")
                Decks.save(r.deck, "Test import")
            }
            "ok" -> gui?.let { g -> act(g) { it.selectButtonOk() } }
            "cancel" -> gui?.let { g -> act(g) { it.selectButtonCancel() } }
            "card" -> {
                val cards = board?.let { b -> b.hand + b.players.flatMap { it.command + it.permanents + it.lands } }.orEmpty()
                val c = cards.firstOrNull { it.name.contains(arg, ignoreCase = true) }
                if (c == null || gui == null) Log.i(TAG, "no card '$arg'")
                else act(gui) { Log.i(TAG, "selectCard ${c.name} -> ${it.selectCard(c.view, null, null)}") }
            }
            "player" -> board?.players?.firstOrNull { it.name.contains(arg, ignoreCase = true) }?.let { p ->
                gui?.let { g -> act(g) { it.selectPlayer(p.view, null) } }
            }
            "answer" -> Prompts.answer(
                when (val p = Prompts.current.value) {
                    null -> null
                    else -> if (arg == "null") null else {
                        val nums = arg.split(',').filter { it.isNotBlank() }.map { it.trim().toInt() }
                        if (p is Prompt.Options) nums.single() else nums
                    }
                })
            "text" -> Prompts.answer(arg)
            "state" -> logState()
            "nav" -> Log.i(TAG, "NAV ${Nav.describe()}")
            "resume" -> GameSession.resume()
            "savefile" -> java.io.File(context.filesDir, "saved-game.txt").takeIf { it.exists() }?.readLines()?.forEach { Log.i(TAG, "FILE $it") }
            "saved" -> Log.i(TAG, "SAVED ${SaveGame.summary()?.let { s -> "turn ${s.turn} " + s.decks.joinToString { it.shortName } }}")
            "check" -> Thread { // legality of every deck, off the main thread
                val bad = Decks.all().mapNotNull { ref -> Decks.problem(Decks.load(ref))?.let { "${ref.name}: $it" } }
                Log.i(TAG, "CHECK ${Decks.all().size} decks, ${bad.size} with problems")
                bad.forEach { Log.i(TAG, "CHECK $it") }
            }.start()
        }
    }

    fun logState() {
        val b = GameSession.board.value ?: run { Log.i(TAG, "no game"); return }
        val g = GameSession.gui.value
        Log.i(TAG, "turn ${b.turn} ${b.activeName}: ${b.phase} mode=${b.mode} | prompt: ${g?.prompt?.value?.replace('\n', ' ')} | buttons: ${g?.buttons?.value}")
        b.players.forEach { p ->
            Log.i(TAG, "${p.name} life ${p.life} ${p.counters} hand ${p.hand} lib ${p.library} | " +
                (p.command + p.permanents + p.lands).joinToString { c ->
                    (if (c.count > 1) "${c.count}x " else "") + c.name + (if (c.stats.isNotEmpty()) " [${c.stats}]" else "") +
                        (if (c.tapped) " (T)" else "") + (if (c.selectable) " *" else "") + (if (c.attacking) " ATK" else "") + (if (c.actionable) " +" else "")
                })
            p.commanders.forEach { Log.i(TAG, "  cmd: ${it.card.name} tax ${it.tax} zone ${it.card.view.zone}") }
            p.damageTaken.forEach { Log.i(TAG, "  cmd dmg: $it") }
        }
        Log.i(TAG, "hand: " + b.hand.joinToString { it.name + (if (it.selectable) " *" else "") + (if (it.actionable) " +" else "") })
        if (b.combat.isNotEmpty()) Log.i(TAG, "combat: " + b.combat.joinToString { "${it.attacker.name} -> ${it.defender?.name} blocked by ${it.blockers.joinToString { b -> b.name }}" })
        if (b.stack.isNotEmpty()) Log.i(TAG, "stack: " + b.stack.joinToString(" | ") { it.text })
        Prompts.current.value?.let { Log.i(TAG, "PENDING ${it.toString().replace('\n', ' ')}") }
        if (b.gameOver) Log.i(TAG, "GAME OVER winner=${b.winner}")
    }
}
