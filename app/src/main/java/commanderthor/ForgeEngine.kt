package commanderthor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import forge.gamemodes.match.HostedMatch
import forge.util.FSerializableFunction
import java.util.concurrent.CountDownLatch
import forge.gui.GuiBase
import forge.gui.interfaces.IGuiBase
import forge.localinstance.properties.ForgePreferences
import forge.model.FModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.lang.reflect.Proxy
import java.util.function.Function
import java.util.zip.ZipInputStream

/** Unpacks Forge's card data on first run and starts the engine, off the main thread. */
object ForgeEngine {
    sealed interface State {
        data class Loading(val step: String) : State
        data class Ready(val cards: Int, val precons: Int, val unpackMs: Long, val initMs: Long) : State
        data class Failed(val error: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading("Starting"))
    val state: StateFlow<State> = _state

    @Volatile private var started = false

    /** Forge's assets dir (holds res/); set before the engine reports Ready. */
    lateinit var dataDir: File
        private set

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        // Forge's AI recurses deeply: give the engine thread a big stack (as Forge's own apps do).
        Thread(null, {
            try {
                load(app)
            } catch (t: Throwable) {
                _state.value = State.Failed(t.stackTraceToString())
            }
        }, "forge-engine", 64L shl 20).start()
    }

    private fun load(context: Context) {
        val dir = File(context.filesDir, "forge")
        dataDir = dir
        var t0 = System.nanoTime()
        val tagFile = File(dir, "res/forge-tag.txt")
        if (!tagFile.exists() || tagFile.readText().trim() != BuildConfig.FORGE_TAG) {
            _state.value = State.Loading("Unpacking card data")
            File(dir, "res").deleteRecursively()
            unzip(context, "forge-res.zip", dir)
        }
        val unpackMs = (System.nanoTime() - t0) / 1_000_000

        _state.value = State.Loading("Loading cards")
        t0 = System.nanoTime()
        GuiBase.setInterface(androidGui(dir.path + "/"))
        GuiBase.setIsAndroid(true)
        // Random-deck generation data isn't shipped (precons and imported decks only).
        FModel.initialize(null, Function<ForgePreferences, Void?> {
            it.setPref(ForgePreferences.FPref.DECKGEN_CARDBASED, false)
            it.setPref(ForgePreferences.FPref.PLAYER_NAME, "You") // else Forge asks for a name before the first game
            it.setPref(ForgePreferences.FPref.UI_RECORD_REPLAYS, false) // the recorder needs Netty, which isn't shipped
            // Desktop-style "pick from the card panels" for every zone; off = board and hand are clickable,
            // other zones and revealed cards come as lists (what Forge's mobile UI does too).
            it.setPref(ForgePreferences.FPref.UI_SELECT_FROM_CARD_DISPLAYS, false)
            null
        })
        Decks.init(dir)
        val initMs = (System.nanoTime() - t0) / 1_000_000

        _state.value = State.Ready(
            cards = FModel.getMagicDb().commonCards.uniqueCards.size,
            precons = Decks.precons.size,
            unpackMs = unpackMs,
            initMs = initMs,
        )
    }

    private fun unzip(context: Context, asset: String, dest: File) {
        val root = dest.canonicalPath + File.separator
        ZipInputStream(context.assets.open(asset).buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val out = File(dest, e.name)
                check(out.canonicalPath.startsWith(root)) { "Bad zip entry ${e.name}" }
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

    /**
     * Forge's platform layer (IGuiBase). The methods a Commander game uses run the UI thread
     * and ask the player through [Prompts]; the rest (skins, sound, downloads, other modes)
     * return a default.
     */
    private fun androidGui(assetsDir: String): IGuiBase =
        Proxy.newProxyInstance(IGuiBase::class.java.classLoader, arrayOf(IGuiBase::class.java)) { proxy, m, args ->
            when (m.name) {
                "getAssetsDir" -> assetsDir
                "getCurrentVersion" -> BuildConfig.FORGE_TAG.removePrefix("forge-")
                "getUserAgent" -> "commander-thor"
                "isLibgdxPort" -> false
                "isRunningOnDesktop" -> false
                "isGuiThread" -> onMain()
                "invokeInEdtNow", "invokeInEdtLater" -> {
                    val r = args[0] as Runnable
                    if (onMain()) r.run() else main.post(r); null
                }
                "invokeInEdtAndWait" -> {
                    val r = args[0] as Runnable
                    if (onMain()) r.run() else CountDownLatch(1).also { l -> main.post { try { r.run() } finally { l.countDown() } } }.await()
                    null
                }
                "runBackgroundTask" -> { Thread(args[1] as Runnable, "forge-bg").start(); null }
                "getNewGuiGame" -> ComposeGuiGame().also { g -> main.post { GameSession.attach(g) } } // network games (Net.kt) get their GUI here
                "hostMatch" -> object : HostedMatch() { // the lobby's (network) games: no "AI can't play these cards" list, as in single-player
                    override fun startMatch(rules: forge.game.GameRules, variants: Set<forge.game.GameType>?, players: List<forge.game.player.RegisteredPlayer>,
                                            guis: Map<forge.game.player.RegisteredPlayer, forge.gui.interfaces.IGuiGame>, playlist: forge.sound.MusicPlaylist?) {
                        rules.setWarnAboutAICards(false)
                        super.startMatch(rules, variants, players, guis, playlist)
                    }
                }
                "getChoices" -> {
                    @Suppress("UNCHECKED_CAST")
                    Prompts.choose(args[0] as String, args[1] as Int, args[2] as Int, (args[3] as Collection<Any?>).toList(),
                        args[5] as FSerializableFunction<Any?, String>?)
                }
                "order" -> {
                    @Suppress("UNCHECKED_CAST")
                    Prompts.order(args[0] as String, args[1] as String, args[4] as List<Any?>, args[5] as List<Any?>?,
                        args[2] as Int, args[3] as Int)
                }
                "chooseCard" -> {
                    @Suppress("UNCHECKED_CAST")
                    Prompts.choose(args[1] as String, 0, 1, args[2] as List<Any?>).firstOrNull()
                }
                "showOptionDialog" -> {
                    @Suppress("UNCHECKED_CAST")
                    Prompts.options(args[1] as String? ?: "", args[0] as String, args[3] as List<String>)
                }
                "showInputDialog" -> {
                    @Suppress("UNCHECKED_CAST")
                    Prompts.ask(Prompt.Input(args[1] as String? ?: "", args[0] as String, args[3] as String? ?: "",
                        (args[4] as List<String>?).orEmpty(), args[5] as Boolean))
                }
                // Forge shows its own errors this way: surface them rather than swallow them.
                "showBugReportDialog" -> {
                    Log.e("Forge", "${args[0]}\n${args[1]}")
                    Prompts.options(args[0] as String, args[1] as String, listOf("OK")); null
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "AndroidGui"
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 1f
                    else -> null
                }
            }
        } as IGuiBase
}
