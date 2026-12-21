package commanderthor

import forge.StaticData
import forge.card.ColorSet
import forge.deck.CardPool
import forge.deck.Deck
import forge.deck.DeckFormat
import forge.deck.DeckRecognizer
import forge.deck.DeckSection
import forge.deck.io.DeckSerializer
import forge.item.PaperCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** A deck on disk: a built-in precon or one the user imported. Both are Forge .dck files. */
data class DeckRef(val file: File, val builtIn: Boolean) {
    /** "Ahoy Mateys (LCC 2023)" for precons, the file name for imported decks. */
    val name: String get() = if (builtIn) Decks.preconName(file.name) else file.nameWithoutExtension
    /** The name without the set, used for AI players. */
    val shortName: String get() = name.substringBefore(" (")
}

/** What the deck lists show without loading the whole deck. */
data class DeckInfo(val ref: DeckRef, val commanders: List<String>, val colors: String)

/** The result of reading pasted text or a file. [deck] is what Save writes. */
data class ImportResult(
    val deck: Deck,
    val cards: Int,
    /** Lines naming cards Forge doesn't have (unknown or not yet implemented). */
    val notFound: List<String>,
    /** Notes such as "moved X from the sideboard to the commander zone". */
    val notes: List<String>,
    /** Cards in the main deck that could be the commander, offered when none was found. */
    val commanderChoices: List<PaperCard>,
    /** Why the deck isn't Commander-legal, or null. */
    val problem: String?,
)

object Decks {
    private lateinit var preconDir: File
    private lateinit var userDir: File

    lateinit var precons: List<DeckRef>
        private set
    private val _mine = MutableStateFlow<List<DeckRef>>(emptyList())
    /** Imported decks, newest name order. */
    val mine: StateFlow<List<DeckRef>> = _mine
    private val _infos = MutableStateFlow<Map<File, DeckInfo>>(emptyMap())
    val infos: StateFlow<Map<File, DeckInfo>> = _infos

    /** Called once by ForgeEngine after the card database is loaded (off the main thread). */
    fun init(forgeDir: File) {
        preconDir = File(forgeDir, "res/quest/commanderprecons")
        userDir = File(forgeDir.parentFile, "decks").apply { mkdirs() } // outside res/, which is replaced on upgrades
        precons = preconDir.listFiles { f -> f.name.endsWith(".dck") }.orEmpty().sortedBy { it.name }.map { DeckRef(it, true) }
        refreshMine()
        _infos.value = (precons + _mine.value).associate { it.file to info(it) }
    }

    fun all(): List<DeckRef> = _mine.value + precons

    private fun refreshMine() {
        _mine.value = userDir.listFiles { f -> f.name.endsWith(".dck") }.orEmpty()
            .sortedBy { it.name.lowercase() }.map { DeckRef(it, false) }
    }

    /** "Ahoy Mateys [LCC] [2023].dck" -> "Ahoy Mateys (LCC 2023)" */
    fun preconName(file: String): String {
        val m = Regex("""^(.*?) \[(\w+)] \[(\d{4})]\s*\.dck$""").find(file) ?: return file.removeSuffix(".dck")
        val (name, set, year) = m.destructured
        return "$name ($set $year)"
    }

    fun load(ref: DeckRef): Deck = DeckSerializer.fromFile(ref.file) ?: error("Can't read deck ${ref.file.name}")

    /** Reads only the [Commander] section, so listing 180+ decks stays quick. */
    private fun info(ref: DeckRef): DeckInfo {
        var inCommander = false
        val names = mutableListOf<String>()
        ref.file.forEachLine { line ->
            val l = line.trim()
            if (l.startsWith("[")) inCommander = l.equals("[Commander]", ignoreCase = true)
            else if (inCommander && l.isNotEmpty()) names += l.substringAfter(' ').substringBefore('|')
        }
        val colors = names.mapNotNull { StaticData.instance().commonCards.getCard(it)?.rules?.colorIdentity }
        return DeckInfo(ref, names, colorLetters(ColorSet.combine(*colors.toTypedArray())))
    }

    fun colorLetters(c: ColorSet): String = buildString {
        if (c.hasWhite()) append('W'); if (c.hasBlue()) append('U'); if (c.hasBlack()) append('B')
        if (c.hasRed()) append('R'); if (c.hasGreen()) append('G')
        if (isEmpty()) append('C')
    }

    fun problem(deck: Deck): String? = DeckFormat.Commander.getDeckConformanceProblem(deck)

    /**
     * Reads a decklist: Forge .dck, or text with lines like "1 Sol Ring" / "1x Sol Ring (CMR) 472",
     * with optional section headers (Commander, Deck, Sideboard). Commanders found in the sideboard
     * (MTGO and Arena exports put them there) are moved to the commander zone.
     */
    fun import(text: String, name: String): ImportResult {
        val lines = text.replace("\r", "").lines()
        val tokens = DeckRecognizer().parseCardList(withoutCategories(fromDek(fromDck(lines))).toTypedArray())
        val deck = Deck(name)
        val notFound = mutableListOf<String>()
        for (t in tokens) {
            when {
                t.type == DeckRecognizer.TokenType.DECK_NAME -> if (name.isBlank()) deck.name = t.text
                t.isCardTokenForDeck -> deck.getOrCreate(t.tokenSection ?: DeckSection.Main).add(t.card, t.quantity)
                t.type == DeckRecognizer.TokenType.UNKNOWN_CARD || t.type == DeckRecognizer.TokenType.UNSUPPORTED_CARD ->
                    notFound += if (t.quantity > 0) "${t.quantity} ${t.text}" else t.text
            }
        }
        val notes = mutableListOf<String>()
        if (deck.commanders.isEmpty()) {
            // MTGO/Arena exports put the commander in the sideboard...
            val side = deck.get(DeckSection.Sideboard)?.toFlatList()?.filter(::canLead).orEmpty()
            if (side.size in 1..2) for (c in side) {
                moveToCommand(deck, c, DeckSection.Sideboard)
                notes += "Moved ${c.name} from the sideboard to the commander zone."
            }
        }
        if (deck.commanders.isEmpty()) {
            // ...and plain "MTGO" text puts it last, after a blank line, with no header.
            val lastBlock = text.replace("\r", "").trim().split(Regex("""\n\s*\n""")).takeIf { it.size > 1 }?.last().orEmpty()
            val last = DeckRecognizer().parseCardList(lastBlock.lines().toTypedArray()).filter { it.isCardTokenForDeck }.map { it.card }
            if (last.size in 1..2 && last.all(::canLead) && last.all { deck.main.contains(it) }) for (c in last) {
                moveToCommand(deck, c, DeckSection.Main)
                notes += "${c.name} (listed last, on its own) is the commander."
            }
        }
        deck.get(DeckSection.Sideboard)?.let { if (!it.isEmpty) notes += "Sideboard (${it.countAll()} cards) is kept but not played." }
        return finish(deck, notFound, notes)
    }

    private fun finish(deck: Deck, notFound: List<String>, notes: List<String>): ImportResult {
        val choices = if (deck.commanders.isEmpty())
            deck.main.toFlatList().filter(::canLead).distinctBy { it.name } else emptyList()
        return ImportResult(deck, deck.allCardsInASinglePool.countAll(), notFound, notes, choices, problem(deck))
    }

    /**
     * Forge .dck: "[Main]" section headers and "1 Sol Ring|CMR|1" lines. Rewritten as plain text so cards
     * Forge doesn't know get reported (its own .dck reader drops them silently).
     */
    private fun fromDck(lines: List<String>): List<String> {
        if (lines.none { it.trim().equals("[metadata]", ignoreCase = true) }) return lines
        var section = ""
        return lines.mapNotNull { raw ->
            val l = raw.trim()
            when {
                l.startsWith("[") && l.endsWith("]") -> { section = l.trim('[', ']').lowercase(); if (section == "metadata") null else section.replaceFirstChar { it.uppercase() } }
                section == "metadata" -> l.takeIf { it.startsWith("Name=") }?.let { "Name: ${it.removePrefix("Name=")}" }
                else -> l.split('|').let { p -> if (p.size > 1) "${p[0].trimEnd('+')} (${p[1]})" else p[0] }
            }
        }
    }

    /** MTGO .dek is XML: <Cards Quantity="1" Sideboard="false" Name="Sol Ring" />. The commander sits in the sideboard. */
    private fun fromDek(lines: List<String>): List<String> {
        if (lines.none { it.contains("<Cards ") }) return lines
        val attr = { l: String, a: String -> Regex("""$a="([^"]*)"""").find(l)?.groupValues?.get(1) }
        val cards = lines.filter { it.contains("<Cards ") }.mapNotNull { l ->
            val name = attr(l, "Name")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&apos;", "'") ?: return@mapNotNull null
            (attr(l, "Sideboard") == "true") to "${attr(l, "Quantity") ?: "1"} $name"
        }
        return listOf("Deck") + cards.filter { !it.first }.map { it.second } + "Sideboard" + cards.filter { it.first }.map { it.second }
    }

    private fun canLead(c: PaperCard) = DeckFormat.Commander.isLegalCommander(c.rules)

    /**
     * Archidekt-style lines carry categories: "1x Sol Ring (cmr) 472 [Ramp]" or "[Commander{top}]".
     * Forge's parser doesn't know them: strip them, and list the commander-tagged lines under a Commander header.
     */
    private fun withoutCategories(lines: List<String>): List<String> {
        val tag = Regex("""\s*\[([^\]]*)]\s*$""")
        if (lines.none { tag.containsMatchIn(it) }) return lines
        val (cmd, rest) = lines.map { l -> tag.find(l)?.let { l.substring(0, it.range.first) to it.groupValues[1] } ?: (l to "") }
            .partition { it.second.contains("commander", ignoreCase = true) }
        return listOf("Commander") + cmd.map { it.first } + "Deck" + rest.map { it.first.replace(Regex("""\^[^^]*\^"""), "") }
    }

    /** Makes [card] (from the main deck) a commander and re-checks the deck. */
    fun chooseCommander(r: ImportResult, card: PaperCard): ImportResult {
        moveToCommand(r.deck, card, DeckSection.Main)
        return finish(r.deck, r.notFound, r.notes + "${card.name} is the commander.")
    }

    private fun moveToCommand(deck: Deck, card: PaperCard, from: DeckSection) {
        deck.get(from)?.remove(card, 1)
        deck.getOrCreate(DeckSection.Commander).add(card, 1)
    }

    /** Saves under a file name made from [name]; returns the new deck. */
    fun save(deck: Deck, name: String): DeckRef {
        val base = name.trim().ifEmpty { deck.name.ifBlank { "Imported deck" } }.replace(Regex("""[\\/:*?"<>|]"""), "_")
        var file = File(userDir, "$base.dck")
        var n = 2
        while (file.exists()) file = File(userDir, "$base ${n++}.dck")
        deck.name = file.nameWithoutExtension
        DeckSerializer.writeDeck(deck, file)
        refreshMine()
        val ref = DeckRef(file, false)
        _infos.value += file to info(ref)
        return ref
    }

    fun delete(ref: DeckRef) {
        if (ref.builtIn) return
        ref.file.delete()
        refreshMine()
        _infos.value -= ref.file
    }

    /** Cards grouped for display: Commander first, then by main type. */
    fun groups(deck: Deck): List<Pair<String, List<Pair<PaperCard, Int>>>> {
        fun type(c: PaperCard) = c.rules.type.let {
            when {
                it.isCreature -> "Creatures"; it.isPlaneswalker -> "Planeswalkers"; it.isBattle -> "Battles"
                it.isInstant -> "Instants"; it.isSorcery -> "Sorceries"; it.isArtifact -> "Artifacts"
                it.isEnchantment -> "Enchantments"; it.isLand -> "Lands"; else -> "Other"
            }
        }
        fun entries(p: CardPool?) = p?.map { it.key to it.value }.orEmpty().sortedBy { it.first.name }
        val main = entries(deck.main).groupBy { type(it.first) }
        val order = listOf("Creatures", "Planeswalkers", "Battles", "Instants", "Sorceries", "Artifacts", "Enchantments", "Lands", "Other")
        return listOfNotNull(entries(deck.get(DeckSection.Commander)).takeIf { it.isNotEmpty() }?.let { "Commander" to it }) +
            order.mapNotNull { t -> main[t]?.let { t to it } } +
            listOfNotNull(entries(deck.get(DeckSection.Sideboard)).takeIf { it.isNotEmpty() }?.let { "Sideboard (not played)" to it })
    }
}
