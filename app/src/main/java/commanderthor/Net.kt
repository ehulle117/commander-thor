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
import forge.gamemodes.net.event.UpdateLobbyPlayerEvent
import forge.gamemodes.net.server.FServerManager
import forge.game.GameType
import forge.gui.interfaces.ILobbyView
import forge.interfaces.IPlayerChangeListener
import forge.localinstance.properties.ForgeNetPreferences.FNetPref
import forge.model.FModel

/**
 * Phase 7 spike: host a game that a second device joins, through Forge's own server and client.
 * Driven from [TestHook] (host:, netstart, join:); no lobby UI yet.
 */
object Net {
    private const val TAG = "CT"
    private var lobby: GameLobby? = null
    private var changes: IPlayerChangeListener? = null

    private val chat = object : IOnlineChatInterface {
        override fun setGameClient(iRemote: IRemote?) {}
        override fun addMessage(message: ChatMessage) { Log.i(TAG, "NET chat ${message.source}: ${message.message}") }
    }

    private fun online(onUpdate: () -> Unit) = object : IOnlineLobby {
        override fun setLobby(l: GameLobby): ILobbyView { lobby = l; return view(onUpdate) }
        override fun setClient(client: FGameClient?) {}
        override fun closeConn(msg: String?) { Log.i(TAG, "NET closed: $msg") }
    }

    private fun view(onUpdate: () -> Unit) = object : ILobbyView {
        override fun update(fullUpdate: Boolean) = onUpdate()
        override fun update(slot: Int, type: LobbySlotType?) = onUpdate()
        override fun setPlayerChangeListener(l: IPlayerChangeListener?) { changes = l }
    }

    private fun describe() = lobby?.let { l -> (0 until l.numberOfSlots).joinToString(" | ") { i ->
        l.getSlot(i).let { "$i ${it.type} ${it.name} deck=${it.deck?.name} ready=${it.isReady}" } } }

    /** Seat 0 is you with [mine]; seat 1 waits for a friend; seats 2-3 are AI with random precons. */
    fun host(mine: DeckRef) {
        FModel.getNetPreferences().setPref(FNetPref.UPnP, "NEVER") // never map a port on the router
        Log.i(TAG, "NET " + NetConnectUtil.host(online { Log.i(TAG, "NET lobby ${describe()}") }, chat).message)
        val l = lobby ?: return
        l.applyVariant(GameType.Commander)
        l.getSlot(0).apply { deck = Decks.load(mine); setIsReady(true) }
        val pool = (Decks.precons - mine).shuffled().iterator()
        repeat(2) {
            l.addSlot()
            val i = l.numberOfSlots - 1
            l.getSlot(i).apply { type = LobbySlotType.AI; name = "AI $i"; deck = Decks.load(pool.next()); setIsReady(true) }
        }
        Log.i(TAG, "NET addresses ${FServerManager.getAllLocalAddresses()} port ${FModel.getNetPreferences().getPrefInt(FNetPref.NET_PORT)}")
        Log.i(TAG, "NET lobby ${describe()}")
    }

    /** Host: start once the friend's seat is ready. */
    fun start() { Log.i(TAG, "NET start ${describe()}"); lobby?.startGame()?.run() }

    /** Join [url] (host:port) and play [mine] once the host's lobby arrives. */
    fun join(url: String, mine: DeckRef) {
        var sent = false
        val msg = NetConnectUtil.join(url, online {
            Log.i(TAG, "NET lobby ${describe()}")
            if (!sent) { sent = true
                changes?.update(-1, UpdateLobbyPlayerEvent.deckUpdate(Decks.load(mine)))
                changes?.update(-1, UpdateLobbyPlayerEvent.isReadyUpdate(true))
            }
        }, chat)
        Log.i(TAG, "NET ${msg.message}")
    }
}
