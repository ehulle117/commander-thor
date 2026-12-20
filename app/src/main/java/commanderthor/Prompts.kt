package commanderthor

import android.os.Looper
import android.util.Log
import forge.game.GameEntityView
import forge.game.card.CardView
import forge.util.FSerializableFunction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CompletableFuture

/**
 * Forge asks the human player questions by calling a GUI method on its game thread and
 * waiting for the return value. Each question becomes a [Prompt] shown on the bottom
 * screen; the game thread blocks until the UI calls [Prompts.answer].
 *
 * Five generic kinds cover all of Forge's dialogs (as in Forge's own mobile UI).
 */
sealed class Prompt {
    abstract val title: String

    /** One thing in a list. [card] lets the UI show card details. */
    data class Item(val label: String, val card: CardView?)

    /** Pick between [min] and [max] items. min = max = -1: just show them (a reveal). Result: picked indexes. */
    data class Choose(override val title: String, val items: List<Item>, val min: Int, val max: Int) : Prompt()

    /**
     * Move items from [source] into an ordered [dest] list. Between [remainingMin] and
     * [remainingMax] items must stay behind in source (-1 = no limit).
     * Result: indexes into source + dest (dest first), in the chosen order.
     */
    data class Order(
        override val title: String, val caption: String, val source: List<Item>, val dest: List<Item>,
        val remainingMin: Int, val remainingMax: Int,
    ) : Prompt()

    /** Pick one button. Result: its index, or -1 if dismissed (only when [cancellable]). */
    data class Options(
        override val title: String, val message: String, val options: List<String>,
        val card: CardView?, val cancellable: Boolean = false,
    ) : Prompt()

    /** Type a value or pick a suggestion. Result: the text, or null for cancel. */
    data class Input(
        override val title: String, val message: String, val initial: String,
        val suggestions: List<String>, val numeric: Boolean,
    ) : Prompt()

    /**
     * Split [total] among [targets], each at most its [maxes] entry. [atLeastOne]: every target needs 1+.
     * Result: amounts per target, or null when skipped (only if [skippable]).
     */
    data class Distribute(
        override val title: String, val source: CardView?, val targets: List<Item>, val maxes: List<Int>,
        val total: Int, val atLeastOne: Boolean, val skippable: Boolean,
    ) : Prompt()
}

object Prompts {
    private class Pending(val prompt: Prompt, val reply: CompletableFuture<Any?>)

    private val _current = MutableStateFlow<Prompt?>(null)
    val current: StateFlow<Prompt?> = _current
    @Volatile private var pending: Pending? = null

    /** Blocks the calling (game) thread until the player answers. One question at a time. */
    @Synchronized
    fun ask(prompt: Prompt): Any? {
        // Waiting on the main thread would freeze the UI that has to answer: never do it.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.e("Prompts", "Prompt on the main thread, cancelled: ${prompt.title}")
            return null
        }
        Log.i(TestHook.TAG, "PROMPT $prompt")
        val p = Pending(prompt, CompletableFuture())
        pending = p
        _current.value = prompt
        return try {
            p.reply.get()
        } finally {
            pending = null
            _current.value = null
        }
    }

    /** Called by the UI with the result type documented on the prompt. */
    fun answer(result: Any?) {
        pending?.reply?.complete(result)
    }

    /** Unblocks a waiting game thread when the game is abandoned. */
    fun cancel() = answer(null)

    // --- helpers that turn Forge's typed lists into prompts and back ---

    fun <T> label(item: T, display: FSerializableFunction<T, String>?): Prompt.Item = when {
        display != null -> Prompt.Item(display.apply(item), item as? CardView)
        item is CardView -> Prompt.Item(item.currentState?.name?.ifEmpty { null } ?: item.toString(), item)
        item is GameEntityView -> Prompt.Item(item.name, null)
        else -> Prompt.Item(item.toString(), null)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> choose(title: String, min: Int, max: Int, choices: List<T>, display: FSerializableFunction<T, String>? = null): List<T> {
        if (choices.isEmpty()) return emptyList()
        val picked = ask(Prompt.Choose(title, choices.map { label(it, display) }, min, max)) as List<Int>?
            ?: return emptyList()
        return picked.map { choices[it] }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> order(title: String, caption: String, source: List<T>, dest: List<T>?, remainingMin: Int, remainingMax: Int): List<T> {
        val all = source + dest.orEmpty()
        val picked = ask(Prompt.Order(title, caption, source.map { label(it, null) }, dest.orEmpty().map { label(it, null) },
            remainingMin, remainingMax)) as List<Int>? ?: return dest.orEmpty()
        return picked.map { all[it] }
    }

    fun options(title: String, message: String, options: List<String>, card: CardView? = null, cancellable: Boolean = false): Int =
        ask(Prompt.Options(title, message, options, card, cancellable)) as Int? ?: -1
}
