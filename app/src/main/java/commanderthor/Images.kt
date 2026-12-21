package commanderthor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.StaticData
import forge.card.CardStateName
import forge.game.card.CardView
import forge.util.ImageUtil
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Card images from Scryfall, fetched when first shown and cached on disk; nothing is bundled.
 * Scryfall's rules: identify the app in User-Agent, stay under 10 requests a second, use their
 * URLs as given. Offline (or for tokens), callers draw a text card instead.
 */
object Images {
    private lateinit var dir: File
    private val memory = LruCache<String, ImageBitmap>(60) // RGB_565 "normal" images are ~0.65 MB each, off the Java heap
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val queued: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val net = Executors.newSingleThreadExecutor { Thread(it, "scryfall").apply { isDaemon = true } }
    /** Bumped whenever an image arrives, so composables asking for one recompose. */
    private val arrived = MutableStateFlow(0)

    fun init(context: Context) { dir = File(context.cacheDir, "cards").apply { mkdirs() } }

    /** The image for what [card] currently shows, or null while loading, offline, or for tokens. */
    @Composable
    fun of(card: CardView): ImageBitmap? {
        arrived.collectAsStateWithLifecycle().value // read it, so an arriving image recomposes the caller
        if (card.currentState.state == CardStateName.FaceDown) return null
        val key = card.currentState.imageKey ?: return null
        if (!key.startsWith("c:")) return null // tokens etc.: text card
        memory.get(key)?.let { return it }
        val file = File(dir, key.removePrefix("c:").replace(Regex("""[^\w.-]"""), "_") + ".jpg")
        if (file.exists()) return decode(file)?.also { memory.put(key, it) } // ponytail: decodes on the main thread (~10 ms); move off it if scrolling stutters
        if (key !in failed && queued.add(key)) {
            val back = card.currentState.state == CardStateName.Backside || card.currentState.state == CardStateName.Meld
            val name = card.currentState.name
            net.execute {
                try { fetch(key, back, name, file) } catch (e: Exception) { Log.w("CT", "image $key: $e"); failed += key }
                queued.remove(key)
            }
        }
        return null
    }

    private fun decode(f: File): ImageBitmap? =
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })?.asImageBitmap()

    private fun fetch(key: String, back: Boolean, name: String, file: File) {
        val urls = buildList {
            ImageUtil.getPaperCardFromImageKey(key)?.let { pc ->
                StaticData.instance().editions.get(pc.edition)?.let { ed ->
                    add(SCRYFALL + ImageUtil.getScryfallDownloadUrl(pc, if (back) "back" else "", ed.scryfallCode, "en", false))
                }
            }
            // Any printing, if Forge's set/number doesn't match Scryfall's.
            add(SCRYFALL + "named?format=image&version=normal&exact=" + URLEncoder.encode(name, "UTF-8") + if (back) "&face=back" else "")
        }
        for (url in urls) {
            try {
                Thread.sleep(120) // under Scryfall's 10 requests per second
                val c = URI(url).toURL().openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "CommanderThor/${BuildConfig.VERSION_NAME}")
                c.setRequestProperty("Accept", "image/*")
                c.connectTimeout = 8000; c.readTimeout = 15000
                if (c.responseCode == 200) {
                    val tmp = File(file.path + ".part")
                    c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.renameTo(file)
                    Log.i("CT", "image ok $key")
                    arrived.value++
                    return
                }
                Log.i("CT", "image ${c.responseCode} $url")
                c.disconnect()
            } catch (e: Exception) {
                Log.i("CT", "image fetch failed ($url): $e")
                break // offline: don't try the fallback either
            }
        }
        failed += key // not again this session
    }

    private const val SCRYFALL = "https://api.scryfall.com/cards/"
}
