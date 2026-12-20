package commanderthor

import android.content.Context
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
        GuiBase.setInterface(headlessGui(dir.path + "/"))
        GuiBase.setIsAndroid(true)
        // Random-deck generation data isn't shipped (precons and imported decks only).
        FModel.initialize(null, Function<ForgePreferences, Void?> {
            it.setPref(ForgePreferences.FPref.DECKGEN_CARDBASED, false); null
        })
        val initMs = (System.nanoTime() - t0) / 1_000_000

        _state.value = State.Ready(
            cards = FModel.getMagicDb().commonCards.uniqueCards.size,
            precons = File(dir, "res/quest/commanderprecons").list()?.size ?: 0,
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

    // ponytail: no-op GUI until Phase 2 plugs in the real IGuiGame; only what engine start-up needs.
    private fun headlessGui(assetsDir: String): IGuiBase =
        Proxy.newProxyInstance(IGuiBase::class.java.classLoader, arrayOf(IGuiBase::class.java)) { proxy, m, args ->
            when (m.name) {
                "getAssetsDir" -> assetsDir
                "getCurrentVersion" -> BuildConfig.FORGE_TAG.removePrefix("forge-")
                "getUserAgent" -> "commander-thor"
                "invokeInEdtNow", "invokeInEdtLater", "invokeInEdtAndWait" -> { (args[0] as Runnable).run(); null }
                "runBackgroundTask" -> { (args[1] as Runnable).run(); null }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "HeadlessGui"
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 1f
                    else -> null
                }
            }
        } as IGuiBase
}
