package commanderthor

import android.util.Log
import forge.gamemodes.match.GameLobby
import forge.gamemodes.match.LobbySlotType
import forge.gamemodes.net.ChatMessage
import forge.gamemodes.net.IOnlineChatInterface
import forge.gamemodes.net.IOnlineLobby
import forge.gamemodes.net.IRemote
import forge.gamemodes.net.NetConnectUtil
import forge.gamemodes.net.client.FGameClient
import forge.gamemodes.net.event.MessageEvent
import forge.gamemodes.net.event.UpdateLobbyPlayerEvent
import forge.gamemodes.net.server.FServerManager
import forge.gamemodes.net.server.HostingServer
import forge.game.GameType
import forge.gui.interfaces.ILobbyView
import forge.interfaces.IPlayerChangeListener
import forge.localinstance.properties.ForgeConstants
import forge.localinstance.properties.ForgeNetPreferences.FNetPref
import forge.localinstance.properties.ForgePreferences.FPref
import forge.model.FModel
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Games with friends on other devices, through Forge's own server and client (same Wi-Fi or Tailscale;
 * nothing of ours on the internet). The host runs the game; a joined device shows it and answers.
 */
object Net {
    private const val TAG = "CT"
    const val PORT = 36743 // Forge's default
    /** A joined device says its app version in chat; the host answers a different one with [REFUSED]. */
    private const val VERSION = "ct-version "
    private const val REFUSED = "ct-refused "
    /** The host quit or cancelled: joined devices stop waiting for it. */
    private const val ENDED = "ct-ended"

    data class Seat(val name: String, val kind: LobbySlotType, val deck: String?, val ready: Boolean, val version: String?)

    /** The lobby as the host sees it (host only). */
    val seats = MutableStateFlow<List<Seat>>(emptyList())
    /** What a joined device is doing, or why it stopped. */
    val status = MutableStateFlow<String?>(null)

    private var lobby: GameLobby? = null
    private var client: FGameClient? = null
    private var changes: IPlayerChangeListener? = null
    private val versions = mutableMapOf<String, String>()
    private var onLobby: () -> Unit = {}

    private fun myName(): String = FModel.getPreferences().getPref(FPref.PLAYER_NAME)

    private val chat = object : IOnlineChatInterface {
        override fun setGameClient(iRemote: IRemote?) {}
        override fun addMessage(message: ChatMessage) {
            val text = message.message.orEmpty()
            Log.i(TAG, "NET chat ${message.source}: $text")
            if (text.startsWith(VERSION) && client == null) { // host: a friend joined
                val name = message.source.orEmpty()
                val theirs = text.removePrefix(VERSION)
                versions[name] = theirs
                if (theirs != BuildConfig.VERSION_NAME)
                    FServerManager.getInstance().broadcast(MessageEvent("$REFUSED$name|$theirs|${BuildConfig.VERSION_NAME}"))
                refresh()
            } else if (message.source == null && !text.startsWith("(") && !text.startsWith("ct-")) {
                // Forge's own news (a friend disconnected, time left to reconnect, AI took over): show it in the game
                GameSession.gui.value?.notice?.let { n ->
                    n.value = text
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ n.compareAndSet(text, null) }, 20_000)
                }
            } else if (text == ENDED && client != null) {
                close()
                stopped("The host ended the game.")
            } else if (text.startsWith(REFUSED) && client != null) { // joined device
                val (name, theirs, host) = text.removePrefix(REFUSED).split('|')
                if (name == myName()) {
                    close()
                    status.value = "The host runs Commander Thor $host and you run $theirs. Both need the same version."
                }
            }
        }
    }

    private fun online() = object : IOnlineLobby {
        override fun setLobby(l: GameLobby): ILobbyView { lobby = l; return view }
        override fun setClient(c: FGameClient?) { client = c }
        override fun closeConn(msg: String?) {
            Log.i(TAG, "NET closed: $msg")
            if (client != null) { client = null; lobby = null; stopped("The connection to the host was lost.") }
        }
    }

    private val view = object : ILobbyView {
        override fun update(fullUpdate: Boolean) = refresh()
        override fun update(slot: Int, type: LobbySlotType?) = refresh()
        override fun setPlayerChangeListener(l: IPlayerChangeListener?) { changes = l }
    }

    private fun refresh() {
        val l = lobby ?: return
        seats.value = (0 until l.numberOfSlots).map { i ->
            l.getSlot(i).let { Seat(it.name.orEmpty(), it.type, it.deck?.name, it.isReady,
                if (i == 0 || it.type == LobbySlotType.AI) BuildConfig.VERSION_NAME else versions[it.name]) }
        }
        Log.i(TAG, "NET lobby " + seats.value.joinToString(" | ") { "${it.kind} ${it.name} deck=${it.deck} ready=${it.ready} v=${it.version}" })
        onLobby()
    }

    /** Network games use your name setting (Forge sends it with your seat). Single-player keeps "You". */
    private fun useName() = FModel.getPreferences().setPref(FPref.PLAYER_NAME, Settings.name.value.trim().ifBlank { "Player" })

    /**
     * Seat 0 is you with [mine]; seats in [friends] (1-3) wait for a friend, the others are AI playing
     * [ai] (by seat - 1; null = random precon). Returns why hosting failed, or null.
     */
    fun host(mine: DeckRef, ai: List<DeckRef?>, friends: Set<Int>): String? {
        close()
        useName()
        FModel.getNetPreferences().setPref(FNetPref.UPnP, "NEVER") // never map a port on the router
        FModel.getNetPreferences().setPref(FNetPref.NET_PORT, PORT.toString())
        onLobby = {}
        val msg = NetConnectUtil.host(online(), chat).message
        Log.i(TAG, "NET $msg")
        val l = lobby ?: return msg ?: "Couldn't start hosting."
        l.applyVariant(GameType.Commander)
        l.getSlot(0).apply { deck = Decks.load(mine); setIsReady(true) }
        val pool = (Decks.precons - mine - ai.filterNotNull().toSet()).shuffled().iterator()
        for (i in 1..3) {
            if (l.numberOfSlots <= i) l.addSlot() // open, for a friend (Forge's lobby starts with seat 1 open)
            if (i !in friends) l.getSlot(i).apply { type = LobbySlotType.AI; name = "AI $i"; deck = Decks.load(ai.getOrNull(i - 1) ?: pool.next()); setIsReady(true) }
        }
        Log.i(TAG, "NET addresses ${addresses()}")
        refresh()
        return null
    }

    /** This device's addresses a friend can type: Wi-Fi, Tailscale (100.x) and the like. */
    fun addresses(): Map<String, String> = runCatching { FServerManager.getAllLocalAddresses() as Map<String, String> }.getOrDefault(emptyMap())

    /** Host: every seat is filled, ready, and on our version. */
    fun canStart(s: List<Seat>) = s.isNotEmpty() && s.all { it.kind != LobbySlotType.OPEN && it.ready && it.version == BuildConfig.VERSION_NAME }

    /** Host: starts the game for everyone (off the main thread: it loads the decks). */
    fun start() { val l = lobby; Thread { l?.startGame()?.run() }.start() }

    /** Join [address] (host, or host:port) and play [mine] once the host's lobby arrives. */
    fun join(address: String, mine: DeckRef) {
        close()
        useName()
        val url = address.trim().let { if (':' in it) it else "$it:$PORT" }
        status.value = "Connecting to $url…"
        var sent = false
        onLobby = {
            if (!sent) { sent = true
                client?.send(MessageEvent(myName(), VERSION + BuildConfig.VERSION_NAME))
                changes?.update(-1, UpdateLobbyPlayerEvent.deckUpdate(Decks.load(mine)))
                changes?.update(-1, UpdateLobbyPlayerEvent.isReadyUpdate(true))
                status.value = "Joined. Waiting for the host to start…"
            }
        }
        Thread {
            val msg = NetConnectUtil.join(url, online(), chat).message.orEmpty()
            Log.i(TAG, "NET $msg")
            if (msg.startsWith(ForgeConstants.CONN_ERROR_PREFIX) || msg == ForgeConstants.INVALID_HOST_COMMAND) {
                client = null; lobby = null
                status.value = "Couldn't reach $url. Check the address, and that both devices are on the same Wi-Fi or Tailscale."
            }
        }.start()
    }

    /** A joined device's game or lobby ended: say why, in the lobby and on the game screen (Quit leaves it). */
    private fun stopped(why: String) {
        status.value = why
        GameSession.gui.value?.let { g -> Prompts.cancel(); g.showPromptMessage(null, why, null); g.updateButtons(null, "OK", "Cancel", false, false, false) }
    }

    /** Leaves or stops whatever network lobby or game there is. */
    fun close() {
        client?.let { c -> client = null; runCatching { c.close() } }
        if (HostingServer.isHosting()) Thread {
            runCatching { FServerManager.getInstance().broadcast(MessageEvent(ENDED)) }
            Thread.sleep(300) // ponytail: lets the message leave before the server closes; a lost one falls back to Forge's reconnect attempts
            runCatching { FServerManager.getInstance().stopServer() }
        }.start()
        lobby = null
        changes = null
        onLobby = {}
        versions.clear()
        seats.value = emptyList()
        status.value = null
    }
}
