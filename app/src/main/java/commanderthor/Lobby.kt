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

private val Good = Ink.Accent
private val Warn = Ink.Warn
private val Bad = Ink.Combat

sealed interface LobbyScreen {
    data object Setup : LobbyScreen
    /** Choosing the deck for a seat: 0 = you, 1-3 = AI opponents. */
    data class Pick(val seat: Int, val back: LobbyScreen = Setup) : LobbyScreen
    data object Import : LobbyScreen
    data object Settings : LobbyScreen
    /** Hosting a game with friends: addresses to read out, who's in, Start. */
    data object Host : LobbyScreen
    /** Joining a friend's game. */
    data object Join : LobbyScreen
}

/** The pre-game screens' state. The bottom screen holds the controls, the top screen shows the deck in focus. */
object Lobby {
    val screen = MutableStateFlow<LobbyScreen>(LobbyScreen.Setup)
    /** Seat 0 is you; a null AI seat gets a random precon. */
    val seats = MutableStateFlow(listOf<DeckRef?>(null, null, null, null))
    /** AI seats (1-3) left open for friends on other devices. */
    val friends = MutableStateFlow(setOf<Int>())
    /** Why hosting failed, shown on the setup screen. */
    val hostProblem = MutableStateFlow<String?>(null)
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
        is LobbyScreen.Pick -> Picker(s.seat, s.back)
        LobbyScreen.Import -> Import()
        LobbyScreen.Settings -> SettingsScreen()
        LobbyScreen.Host -> HostScreen()
        LobbyScreen.Join -> JoinScreen()
    }
}

@Composable
private fun Setup() {
    val seats by Lobby.seats.collectAsStateWithLifecycle()
    val friends by Lobby.friends.collectAsStateWithLifecycle()
    val infos by Decks.infos.collectAsStateWithLifecycle()
    val engine by ForgeEngine.state.collectAsStateWithLifecycle()
    // Read once each time this screen opens (e.g. after a game); needs the decks loaded.
    val saved = remember(engine) { if (engine is ForgeEngine.State.Ready) SaveGame.summary() else null }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (saved != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavButton("Resume game", key = "resume") { GameSession.resume() }
            Text("Turn ${saved.turn}: ${saved.decks.first().shortName} vs ${saved.decks.drop(1).joinToString { it.shortName }}",
                fontSize = 12.sp, color = Ink.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val problem by SaveGame.problem.collectAsStateWithLifecycle()
        problem?.let { Text(it, color = Warn, fontSize = 12.sp) }
        Text("New game", style = MaterialTheme.typography.titleLarge)
        seats.forEachIndexed { i, ref ->
            Row(Modifier.fillMaxWidth().nav("seat" to i) { Lobby.go(LobbyScreen.Pick(i)) }.clickable { Lobby.go(LobbyScreen.Pick(i)) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val friend = i in friends
                Text(if (i == 0) "You" else if (friend) "Friend" else "AI $i", Modifier.width(64.dp), fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f)) {
                    Text(if (friend) "Open: a friend joins from their device" else ref?.name ?: if (i == 0) "Choose your deck" else "Random precon",
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!friend) ref?.let { infos[it.file] }?.let { Text(subtitle(it), fontSize = 12.sp, color = Ink.Muted, maxLines = 1) }
                }
                Text("Change", color = MaterialTheme.colorScheme.primary)
            }
        }
        val hostProblem by Lobby.hostProblem.collectAsStateWithLifecycle()
        hostProblem?.let { Text(it, color = Warn, fontSize = 12.sp) }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (friends.isNotEmpty()) NavButton("Host game", enabled = seats[0] != null) {
                Lobby.hostProblem.value = Net.host(seats[0]!!, seats.drop(1), friends)
                if (Lobby.hostProblem.value == null) Lobby.go(LobbyScreen.Host)
            } else {
                val start = { GameSession.start(seats[0]!!, seats.drop(1)) }
                if (saved != null && seats[0] != null) ConfirmButton("Start game", "Tap again: ends the saved game", navKey = "Start game", onConfirm = start)
                else NavButton("Start game", enabled = seats[0] != null, onClick = start)
            }
            NavButton("Join a game", outlined = true) { Lobby.go(LobbyScreen.Join) }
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
        val name by Settings.name.collectAsStateWithLifecycle()
        val field = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        OutlinedTextField(name, { Settings.setName(it.take(24)) }, Modifier.fillMaxWidth().focusRequester(field).nav("name") { field.requestFocus(); keyboard?.show() },
            label = { Text("Your name in games with friends") }, singleLine = true)
        Settings.all.forEach { t ->
            val on by t.on.collectAsStateWithLifecycle()
            val flip = { t.set(!on) }
            Row(Modifier.fillMaxWidth().nav(t.key, onActivate = flip).clickable(onClick = flip).padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.label)
                    Text(t.help, fontSize = 12.sp, color = Ink.Muted)
                }
                androidx.compose.material3.Switch(on, { t.set(it) })
            }
        }
    }
}

private fun subtitle(i: DeckInfo) = "${i.commanders.joinToString(" + ").ifEmpty { "No commander" }} · ${i.colors}"

@Composable
private fun Picker(seat: Int, back: LobbyScreen) {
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
    NavKey(Nav.Btn.B) { Lobby.go(back) }
    NavKey(Nav.Btn.X) { if (preview != null || seat > 0) choose(seat, preview, back) }
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavButton("‹ Back (B)", key = "back", outlined = true) { Lobby.go(back) }
            Text(if (seat == 0) "Your deck" else "Seat ${seat + 1}: an AI's deck, or a friend", style = MaterialTheme.typography.titleMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(search).nav("search") { search.requestFocus(); keyboard?.show() }, placeholder = { Text("Search name or commander") }, singleLine = true)
            "WUBRG".forEach { c ->
                val on = c in colors
                val toggle = { colors = if (on) colors.replace(c.toString(), "") else colors + c }
                Box(Modifier.nav("color" to c, onActivate = toggle).background(if (on) MaterialTheme.colorScheme.primary else Ink.Raised, MaterialTheme.shapes.small)
                    .clickable(onClick = toggle).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(c.toString(), color = if (on) Ink.Ground else Ink.Text, fontWeight = FontWeight.Bold)
                }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (seat > 0) item { DeckRow("friend", "A friend", "Joins from their own Commander Thor, on the same Wi-Fi or Tailscale", false) {
                Lobby.friends.value = Lobby.friends.value + seat
                Lobby.go(LobbyScreen.Setup)
            } }
            if (seat > 0) item { DeckRow("random", "Random precon", "Picked when the game starts", preview == null) { Lobby.preview.value = null } }
            items(decks, key = { it.file.path }) { ref ->
                val info = infos[ref.file]
                DeckRow(ref.file.path, (if (ref.builtIn) "" else "★ ") + ref.name, info?.let(::subtitle) ?: "", ref == preview) { Lobby.preview.value = ref }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val p = preview
            NavButton("Use this deck (X)", key = "use", enabled = p != null || seat > 0) { choose(seat, p, back) }
            if (p != null && !p.builtIn) ConfirmButton("Delete", "Tap again to delete", key = p) {
                Decks.delete(p)
                Lobby.seats.value = Lobby.seats.value.map { if (it == p) null else it }
                Lobby.preview.value = null
            }
            Text("${decks.size} deck${if (decks.size == 1) "" else "s"} · ★ = imported", fontSize = 12.sp, color = Ink.Muted)
        }
    }
}

private fun choose(seat: Int, ref: DeckRef?, back: LobbyScreen = LobbyScreen.Setup) {
    Lobby.seats.value = Lobby.seats.value.toMutableList().also { it[seat] = ref }
    Lobby.friends.value = Lobby.friends.value - seat
    Lobby.go(back)
}

@Composable
private fun DeckRow(key: Any, title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().nav(key, onActivate = onClick)
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 6.dp)) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

@Composable
private fun HostScreen() {
    val seats by Net.seats.collectAsStateWithLifecycle()
    val addresses = remember { Net.addresses() }
    val cancel = { Net.close(); Lobby.go(LobbyScreen.Setup) }
    NavKey(Nav.Btn.B, cancel)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Hosting", style = MaterialTheme.typography.titleLarge)
        Text("Friends choose Join a game and type one of these addresses:", color = Ink.Muted, fontSize = 13.sp)
        if (addresses.isEmpty()) Text("No network found. Connect to Wi-Fi or Tailscale.", color = Warn)
        addresses.forEach { (kind, ip) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ip, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(200.dp))
                Text(if (ip.startsWith("100.")) "Tailscale" else kind, color = Ink.Muted)
            }
        }
        HorizontalDivider()
        seats.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when { i == 0 -> "You"; s.kind == forge.gamemodes.match.LobbySlotType.AI -> "AI $i"; else -> "Friend" },
                    Modifier.width(64.dp), fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f)) {
                    when {
                        s.kind == forge.gamemodes.match.LobbySlotType.OPEN -> Text("Waiting for a friend…", color = Ink.Muted)
                        s.version != BuildConfig.VERSION_NAME -> Text("${s.name} runs Commander Thor ${s.version ?: "(checking…)"}; you run ${BuildConfig.VERSION_NAME}", color = Warn)
                        else -> {
                            Text(if (i == 0 || s.kind == forge.gamemodes.match.LobbySlotType.AI) s.deck.orEmpty() else "${s.name} · ${s.deck ?: "choosing a deck"}",
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.kind == forge.gamemodes.match.LobbySlotType.REMOTE && !s.ready) Text("Not ready", color = Ink.Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavButton("Start game", enabled = Net.canStart(seats)) { Lobby.go(LobbyScreen.Setup); Net.start() }
            NavButton("Cancel (B)", key = "cancel", outlined = true, onClick = cancel)
        }
    }
}

@Composable
private fun JoinScreen() {
    val seats by Lobby.seats.collectAsStateWithLifecycle()
    val hosts by Settings.hosts.collectAsStateWithLifecycle()
    val status by Net.status.collectAsStateWithLifecycle()
    var address by remember { mutableStateOf(hosts.firstOrNull().orEmpty()) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val back = { Net.close(); Lobby.go(LobbyScreen.Setup) }
    val mine = seats[0]
    val join = { if (mine != null && address.isNotBlank()) { keyboard?.hide(); Settings.joined(address.trim()); Net.join(address, mine) } }
    NavKey(Nav.Btn.B, back)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavButton("‹ Back (B)", key = "back", outlined = true, onClick = back)
            Text("  Join a game", style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.fillMaxWidth().nav("seat" to 0) { Lobby.go(LobbyScreen.Pick(0, LobbyScreen.Join)) }.clickable { Lobby.go(LobbyScreen.Pick(0, LobbyScreen.Join)) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Your deck", Modifier.width(96.dp), fontWeight = FontWeight.Bold)
            Text(mine?.name ?: "Choose your deck", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Change", color = MaterialTheme.colorScheme.primary)
        }
        OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth().focusRequester(field).nav("address") { field.requestFocus(); keyboard?.show() },
            label = { Text("Host's address, as shown on their Hosting screen") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri))
        if (hosts.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            hosts.forEach { h -> NavButton(h, key = "host" to h, outlined = true) { address = h } }
        }
        val busy = status?.let { it.startsWith("Joined") || it.startsWith("Connecting") } == true
        NavButton("Join", enabled = mine != null && address.isNotBlank() && !busy, onClick = join)
        status?.let { Text(it, color = if (busy) Ink.Muted else Warn) }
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
        report?.notes?.forEach { Text(it, color = Ink.Muted, fontSize = 13.sp) }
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
