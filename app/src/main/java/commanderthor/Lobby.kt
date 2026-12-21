package commanderthor

import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import forge.deck.Deck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Good = Color(0xFF66BB6A)
private val Warn = Color(0xFFFFB74D)
private val Bad = Color(0xFFEF5350)

sealed interface LobbyScreen {
    data object Setup : LobbyScreen
    /** Choosing the deck for a seat: 0 = you, 1-3 = AI opponents. */
    data class Pick(val seat: Int) : LobbyScreen
    data object Import : LobbyScreen
    data object Settings : LobbyScreen
}

/** The pre-game screens' state. The bottom screen holds the controls, the top screen shows the deck in focus. */
object Lobby {
    val screen = MutableStateFlow<LobbyScreen>(LobbyScreen.Setup)
    /** Seat 0 is you; a null AI seat gets a random precon. */
    val seats = MutableStateFlow(listOf<DeckRef?>(null, null, null, null))
    /** The deck shown on the top screen. */
    val preview = MutableStateFlow<DeckRef?>(null)
    val importName = MutableStateFlow("")
    val importText = MutableStateFlow("")
    val importResult = MutableStateFlow<ImportResult?>(null)
    /** Set by MainActivity: opens the system file picker, which then calls [fileOpened]. */
    var openFile: (() -> Unit)? = null

    fun fileOpened(name: String?, text: String) {
        importName.value = name?.substringBeforeLast('.') ?: ""
        importText.value = text
        importResult.value = null
    }

    fun go(s: LobbyScreen) {
        screen.value = s
        preview.value = (s as? LobbyScreen.Pick)?.let { seats.value[it.seat] }
    }
}

// ---------------------------------------------------------------- bottom screen

@Composable
fun LobbyBottom() {
    val state by ForgeEngine.state.collectAsStateWithLifecycle()
    val screen by Lobby.screen.collectAsStateWithLifecycle()
    if (state !is ForgeEngine.State.Ready) {
        Box(Modifier.fillMaxSize().padding(24.dp)) { Text("Loading…") }
        return
    }
    when (val s = screen) {
        LobbyScreen.Setup -> Setup()
        is LobbyScreen.Pick -> Picker(s.seat)
        LobbyScreen.Import -> Import()
        LobbyScreen.Settings -> SettingsScreen()
    }
}

@Composable
private fun Setup() {
    val seats by Lobby.seats.collectAsStateWithLifecycle()
    val infos by Decks.infos.collectAsStateWithLifecycle()
    val engine by ForgeEngine.state.collectAsStateWithLifecycle()
    // Read once each time this screen opens (e.g. after a game); needs the decks loaded.
    val saved = remember(engine) { if (engine is ForgeEngine.State.Ready) SaveGame.summary() else null }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (saved != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavButton("Resume game", key = "resume") { GameSession.resume() }
            Text("Turn ${saved.turn}: ${saved.decks.first().shortName} vs ${saved.decks.drop(1).joinToString { it.shortName }}",
                fontSize = 12.sp, color = Color.Gray, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val problem by SaveGame.problem.collectAsStateWithLifecycle()
        problem?.let { Text(it, color = Warn, fontSize = 12.sp) }
        Text("New game", style = MaterialTheme.typography.titleLarge)
        seats.forEachIndexed { i, ref ->
            Row(Modifier.fillMaxWidth().nav("seat" to i) { Lobby.go(LobbyScreen.Pick(i)) }.clickable { Lobby.go(LobbyScreen.Pick(i)) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (i == 0) "You" else "AI $i", Modifier.width(56.dp), fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f)) {
                    Text(ref?.name ?: if (i == 0) "Choose your deck" else "Random precon", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ref?.let { infos[it.file] }?.let { Text(subtitle(it), fontSize = 12.sp, color = Color.Gray, maxLines = 1) }
                }
                Text("Change", color = MaterialTheme.colorScheme.primary)
            }
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val start = { GameSession.start(seats[0]!!, seats.drop(1)) }
            if (saved != null && seats[0] != null) ConfirmButton("Start game", "Tap again: ends the saved game", navKey = "Start game", onConfirm = start)
            else NavButton("Start game", enabled = seats[0] != null, onClick = start)
            NavButton("Import a deck", outlined = true) { Lobby.go(LobbyScreen.Import) }
            NavButton("Settings", outlined = true) { Lobby.go(LobbyScreen.Settings) }
        }
    }
}

@Composable
private fun SettingsScreen() {
    val back = { Lobby.go(LobbyScreen.Setup) }
    NavKey(Nav.Btn.B, back)
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavButton("‹ Back (B)", key = "back", outlined = true, onClick = back)
            Text("  Settings", style = MaterialTheme.typography.titleMedium)
        }
        Settings.all.forEach { t ->
            val on by t.on.collectAsStateWithLifecycle()
            val flip = { t.set(!on) }
            Row(Modifier.fillMaxWidth().nav(t.key, onActivate = flip).clickable(onClick = flip).padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.label)
                    Text(t.help, fontSize = 12.sp, color = Color.Gray)
                }
                androidx.compose.material3.Switch(on, { t.set(it) })
            }
        }
    }
}

private fun subtitle(i: DeckInfo) = "${i.commanders.joinToString(" + ").ifEmpty { "No commander" }} · ${i.colors}"

@Composable
private fun Picker(seat: Int) {
    val myDecks by Decks.mine.collectAsStateWithLifecycle()
    val infos by Decks.infos.collectAsStateWithLifecycle()
    val preview by Lobby.preview.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var colors by remember { mutableStateOf("") }
    val decks = (myDecks + Decks.precons).filter { ref ->
        val info = infos[ref.file]
        (query.isBlank() || ref.name.contains(query, true) || info?.commanders?.any { it.contains(query, true) } == true) &&
            colors.all { info?.colors?.contains(it) == true }
    }

    val search = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    NavKey(Nav.Btn.B) { Lobby.go(LobbyScreen.Setup) }
    NavKey(Nav.Btn.X) { if (preview != null || seat > 0) choose(seat, preview) }
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavButton("‹ Back (B)", key = "back", outlined = true) { Lobby.go(LobbyScreen.Setup) }
            Text(if (seat == 0) "Your deck" else "Deck for AI $seat", style = MaterialTheme.typography.titleMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(search).nav("search") { search.requestFocus(); keyboard?.show() }, placeholder = { Text("Search name or commander") }, singleLine = true)
            "WUBRG".forEach { c ->
                val on = c in colors
                val toggle = { colors = if (on) colors.replace(c.toString(), "") else colors + c }
                Box(Modifier.nav("color" to c, onActivate = toggle).background(if (on) MaterialTheme.colorScheme.primary else Color.DarkGray, MaterialTheme.shapes.small)
                    .clickable(onClick = toggle).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(c.toString(), color = if (on) Color.Black else Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (seat > 0) item { DeckRow("random", "Random precon", "Picked when the game starts", preview == null) { Lobby.preview.value = null } }
            items(decks, key = { it.file.path }) { ref ->
                val info = infos[ref.file]
                DeckRow(ref.file.path, (if (ref.builtIn) "" else "★ ") + ref.name, info?.let(::subtitle) ?: "", ref == preview) { Lobby.preview.value = ref }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val p = preview
            NavButton("Use this deck (X)", key = "use", enabled = p != null || seat > 0) { choose(seat, p) }
            if (p != null && !p.builtIn) ConfirmButton("Delete", "Tap again to delete", key = p) {
                Decks.delete(p)
                Lobby.seats.value = Lobby.seats.value.map { if (it == p) null else it }
                Lobby.preview.value = null
            }
            Text("${decks.size} deck${if (decks.size == 1) "" else "s"} · ★ = imported", fontSize = 12.sp, color = Color.Gray)
        }
    }
}

private fun choose(seat: Int, ref: DeckRef?) {
    Lobby.seats.value = Lobby.seats.value.toMutableList().also { it[seat] = ref }
    Lobby.go(LobbyScreen.Setup)
}

@Composable
private fun DeckRow(key: Any, title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().nav(key, onActivate = onClick)
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 6.dp)) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Import() {
    val name by Lobby.importName.collectAsStateWithLifecycle()
    val text by Lobby.importText.collectAsStateWithLifecycle()
    val result by Lobby.importResult.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val nameField = remember { FocusRequester() }
    val textField = remember { FocusRequester() }
    val back = { Lobby.importResult.value = null; Lobby.go(LobbyScreen.Setup) }
    NavKey(Nav.Btn.B, back)

    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavButton("‹ Back (B)", key = "back", outlined = true, onClick = back)
            Text("Import a deck", style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavButton("Paste", outlined = true) {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                Lobby.importText.value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                Lobby.importResult.value = null
            }
            NavButton("Open file…", outlined = true) { Lobby.openFile?.invoke() }
            OutlinedTextField(name, { Lobby.importName.value = it }, Modifier.weight(1f).focusRequester(nameField).nav("name") { nameField.requestFocus(); keyboard?.show() }, label = { Text("Deck name") }, singleLine = true)
        }
        OutlinedTextField(text, { Lobby.importText.value = it; Lobby.importResult.value = null }, Modifier.fillMaxWidth().weight(1f).focusRequester(textField).nav("text") { textField.requestFocus(); keyboard?.show() },
            placeholder = { Text("1 Sol Ring\n1 Command Tower\n…\nOne card per line. A \"Commander\" header line marks the commander.") },
            textStyle = MaterialTheme.typography.bodySmall)
        val r = result
        if (r == null) {
            NavButton(if (busy) "Checking…" else "Check deck", key = "check", enabled = text.isNotBlank() && !busy) {
                busy = true
                scope.launch {
                    Lobby.importResult.value = withContext(Dispatchers.Default) { Decks.import(text, name) }
                    busy = false
                }
            }
        } else {
            if (r.commanderChoices.isNotEmpty()) {
                Text("No commander found. Choose one:", color = Warn)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.commanderChoices.take(8).forEach { c ->
                        NavButton(c.name, key = "cmd" to c.name, outlined = true) { Lobby.importResult.value = Decks.chooseCommander(r, c) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NavButton("Save and use", key = "save", enabled = r.deck.commanders.isNotEmpty()) {
                    val ref = Decks.save(r.deck, name)
                    Lobby.importText.value = ""; Lobby.importName.value = ""; Lobby.importResult.value = null
                    choose(0, ref)
                }
                Text(if (r.problem == null) "Commander-legal" else "Not legal: ${r.problem}",
                    color = if (r.problem == null) Good else Warn, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * A button that asks for a second tap before acting. Compose dialogs don't appear on the bottom
 * screen (a Presentation window), so confirmations happen in place. A new [key] resets it.
 */
@Composable
fun ConfirmButton(label: String, confirmLabel: String, key: Any? = null, navKey: Any = label, onConfirm: () -> Unit) {
    var armed by remember(key) { mutableStateOf(false) }
    val click = { if (armed) { armed = false; onConfirm() } else armed = true }
    val m = Modifier.nav(navKey, onActivate = click)
    if (armed) Button(click, m, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Bad)) { Text(confirmLabel) }
    else OutlinedButton(click, m) { Text(label) }
}

// ---------------------------------------------------------------- top screen

/** The top screen before a game: the import report, the deck being picked, or nothing. */
@Composable
fun LobbyTop(fallback: @Composable () -> Unit) {
    val screen by Lobby.screen.collectAsStateWithLifecycle()
    val result by Lobby.importResult.collectAsStateWithLifecycle()
    val preview by Lobby.preview.collectAsStateWithLifecycle()
    val r = result
    val p = preview
    when {
        screen == LobbyScreen.Import && r != null -> DeckDetail(r.deck.name.ifBlank { "Imported deck" }, r.deck, r)
        screen is LobbyScreen.Pick && p != null -> {
            val deck by produceState<Deck?>(null, p) { value = withContext(Dispatchers.IO) { runCatching { Decks.load(p) }.getOrNull() } }
            deck?.let { DeckDetail(p.name, it, null) } ?: Box(Modifier.padding(24.dp)) { Text("Loading ${p.name}…") }
        }
        else -> fallback()
    }
}

@Composable
private fun DeckDetail(title: String, deck: Deck, report: ImportResult?) {
    val problem = report?.problem ?: if (report == null) Decks.problem(deck) else null
    val count = deck.allCardsInASinglePool.countAll()
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        val ci = forge.card.ColorSet.combine(*deck.commanders.map { it.rules.colorIdentity }.toTypedArray())
        Text("${deck.commanders.joinToString(" + ") { it.name }.ifEmpty { "No commander" }} · ${Decks.colorLetters(ci)} · " +
            "$count cards (main ${deck.main.countAll()})")
        Text(if (problem == null) "Commander-legal" else "Not Commander-legal: $problem", color = if (problem == null) Good else Warn)
        report?.notFound?.takeIf { it.isNotEmpty() }?.let {
            Text("Not in Forge (${it.size}), left out: ${it.joinToString(", ")}", color = Bad)
        }
        report?.notes?.forEach { Text(it, color = Color.Gray, fontSize = 13.sp) }
        HorizontalDivider()
        // One list (headers + cards) poured into 4 even columns, like a printed decklist.
        val lines = Decks.groups(deck).flatMap { (group, cards) ->
            listOf("#$group (${cards.sumOf { it.second }})") + cards.map { (card, n) -> "$n  ${card.name}" }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            lines.chunked(maxOf(20, (lines.size + 3) / 4)).forEach { col ->
                Column(Modifier.weight(1f)) {
                    col.forEach { l ->
                        if (l.startsWith("#")) Text(l.drop(1), fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        else Text(l, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
