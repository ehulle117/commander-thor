package commanderthor

import forge.LobbyPlayer
import forge.deck.CardPool
import forge.game.GameEntityView
import forge.game.card.CardView
import forge.game.phase.PhaseType
import forge.game.player.DelayedReveal
import forge.game.player.IHasIcon
import forge.game.player.PlayerView
import forge.game.spellability.SpellAbilityView
import forge.gamemodes.net.NetworkGuiGame
import forge.gui.interfaces.IGuiGame
import forge.item.PaperCard
import forge.localinstance.skin.FSkinProp
import forge.player.PlayerZoneUpdate
import forge.trackable.TrackableCollection
import forge.util.FSerializableFunction
import forge.util.ITriggerEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The human player's view of one game: Forge calls these methods on its game thread.
 * Display updates only bump [version] (the UI re-reads Forge's views); questions go to [Prompts].
 */
class ComposeGuiGame : NetworkGuiGame() { // NetworkGuiGame: the same class also draws a joined (network) game
    data class Buttons(val ok: String, val cancel: String, val okEnabled: Boolean, val cancelEnabled: Boolean)

    private val _version = MutableStateFlow(0L)
    /** Changes whenever anything on the board may have changed. */
    val version: StateFlow<Long> = _version
    val prompt = MutableStateFlow("")
    val buttons = MutableStateFlow(Buttons("OK", "Cancel", false, false))
    val gameOver = MutableStateFlow(false)
    /** Network news shown above the headline: a dropped connection, a friend reconnecting, an AI taking a seat. */
    val notice = MutableStateFlow<String?>(null)
    /** A joined device that lost the host: Forge drops what's pressed meanwhile, so the buttons are off. */
    val offline = MutableStateFlow(false)

    /** A joined device's own connection to the host (Forge retries 5 times over about 2 minutes). */
    override fun onReconnectStateChanged(state: forge.gamemodes.net.client.FGameClient.ReconnectState, attemptIndex: Int, nextDelaySeconds: Int) {
        offline.value = state != forge.gamemodes.net.client.FGameClient.ReconnectState.CONNECTED
        notice.value = when (state) {
            forge.gamemodes.net.client.FGameClient.ReconnectState.CONNECTED -> null
            forge.gamemodes.net.client.FGameClient.ReconnectState.RECONNECTING -> "Connection to the host lost. Reconnecting (try ${attemptIndex + 1} of 5)…"
            forge.gamemodes.net.client.FGameClient.ReconnectState.FAILED -> "Couldn't reach the host. If their game is still on, Quit and join again to retake your seat."
            forge.gamemodes.net.client.FGameClient.ReconnectState.SEAT_LOST -> "The host gave your seat to the AI."
        }
        bump()
    }

    private fun bump() { _version.value++ }

    // --- display updates ---
    override fun updateCurrentPlayer(player: PlayerView?) = bump()
    override fun openView(myPlayers: TrackableCollection<PlayerView>?) {
        // A joined device: the host decides its stops and playable marks from these settings, sent once here
        // as Forge's own apps do (a no-op in games we host). ponytail: changes mid-game reach the host next game.
        Settings.toForge()
        seedYieldStateOnHost()
        // Network games (ours hosted or joined) get their screens now: Forge makes this GUI before the game exists.
        if (GameSession.gui.value !== this) android.os.Handler(android.os.Looper.getMainLooper()).post { Lobby.go(LobbyScreen.Setup); GameSession.attach(this) }
        bump()
    }
    override fun showPromptMessage(playerView: PlayerView?, message: String?, card: CardView?) {
        cancelAwaitNextInput()
        prompt.value = message.orEmpty()
        android.util.Log.i(TestHook.TAG, "MSG ${message?.replace('\n', ' ')}")
        bump() // the board's mode comes from the prompt and buttons
    }
    override fun updateButtons(owner: PlayerView?, label1: String, label2: String, enable1: Boolean, enable2: Boolean, focus1: Boolean) {
        buttons.value = Buttons(label1, label2, enable1, enable2)
        android.util.Log.i(TestHook.TAG, "BUTTONS ${buttons.value}")
        bump()
    }
    override fun updatePhase(saveState: Boolean) = bump()
    override fun updateTurn(player: PlayerView?) = bump()
    override fun updateStack() = bump()
    override fun updateZones(zonesToUpdate: Iterable<PlayerZoneUpdate>?) = bump()
    override fun updateCards(cards: Iterable<CardView>?) = bump()
    override fun updateLives(livesUpdate: Iterable<PlayerView>?) = bump()
    override fun updateManaPool(manaPoolUpdate: Iterable<PlayerView>?) = bump()
    override fun refreshField() = bump()
    override fun showCombat() = bump()
    // Targets, picks and playable cards: Forge doesn't send an update for these.
    override fun setSelection(next: forge.gamemodes.match.Selection) { super.setSelection(next); bump() }
    override fun finishGame() { gameOver.value = true; bump() }

    // ponytail: no art, sounds or animations yet (Phase 4): these have nothing to show.
    /** The card Forge last pointed at; while targeting, the spell or ability's source. */
    @Volatile var shownCard: CardView? = null
    override fun setCard(card: CardView?) { shownCard = card }
    override fun setPanelSelection(hostCard: CardView?) {}
    override fun setPlayerAvatar(player: LobbyPlayer?, ihi: IHasIcon?) {}
    override fun alertUser() {}
    override fun flashIncorrectAction() {}

    // --- questions ---
    // Answers are plain java.util collections: in a network game they go back to the host, whose class
    // filter refuses Kotlin's own (EmptyList, SingletonList, ...).
    override fun message(message: String, title: String?) {
        Prompts.options(title ?: "Forge", message, listOf("OK"))
    }
    override fun showErrorDialog(message: String, title: String?) {
        Prompts.options(title ?: "Error", message, listOf("OK"))
    }
    override fun showConfirmDialog(message: String, title: String?, yes: String, no: String, defaultYes: Boolean) =
        Prompts.options(title.orEmpty(), message, listOf(yes, no)) == 0
    override fun showOptionDialog(message: String, title: String?, icon: FSkinProp?, options: List<String>, defaultOption: Int) =
        Prompts.options(title.orEmpty(), message, options)
    override fun showInputDialog(message: String, title: String?, icon: FSkinProp?, initialInput: String?,
                                 inputOptions: List<String>?, isNumeric: Boolean): String? =
        Prompts.ask(Prompt.Input(title.orEmpty(), message, initialInput.orEmpty(), inputOptions.orEmpty(), isNumeric)) as String?
    override fun confirm(c: CardView?, question: String, defaultIsYes: Boolean, options: List<String>) =
        Prompts.options("", question, options, c) == 0

    override fun <T> getChoices(message: String, min: Int, max: Int, choices: List<T>, selected: List<T>?,
                                display: FSerializableFunction<T, String>?): List<T> =
        ArrayList(Prompts.choose(message, min, max, choices, display))

    override fun <T> order(title: String, top: String, remainingObjectsMin: Int, remainingObjectsMax: Int,
                           sourceChoices: List<T>, destChoices: List<T>?, referenceCard: CardView?,
                           sideboardingMode: Boolean, showRememberCheckbox: Boolean): IGuiGame.OrderResult<T> =
        IGuiGame.OrderResult(ArrayList(Prompts.order(title, top, sourceChoices, destChoices, remainingObjectsMin, remainingObjectsMax)), false)

    override fun chooseSingleEntityForEffect(title: String, optionList: List<GameEntityView>, delayedReveal: DelayedReveal?,
                                             isOptional: Boolean): GameEntityView? {
        if (delayedReveal != null && delayedReveal.cards.isNotEmpty()) reveal(delayedReveal.messagePrefix, delayedReveal.cards.toList())
        return if (isOptional) oneOrNone(title, optionList) else one(title, optionList)
    }

    override fun chooseEntitiesForEffect(title: String, optionList: List<GameEntityView>, min: Int, max: Int,
                                         delayedReveal: DelayedReveal?): List<GameEntityView> {
        if (delayedReveal != null) reveal(delayedReveal.messagePrefix, delayedReveal.cards.toList())
        // Same mapping as Forge's mobile UI: limits on what's picked become limits on what's left.
        val remainingMin = if (max >= 0) optionList.size - max else -1
        val remainingMax = if (min >= 0) optionList.size - min else -1
        return ArrayList(Prompts.order(title, "Selected", optionList, null, remainingMin, remainingMax))
    }

    override fun getAbilityToPlay(hostCard: CardView?, abilities: List<SpellAbilityView>, triggerEvent: ITriggerEvent?): SpellAbilityView? =
        when (abilities.size) {
            0 -> null
            1 -> abilities[0]
            else -> oneOrNone("Choose an ability to play", abilities)
        }

    override fun assignCombatDamage(attacker: CardView, blockers: List<CardView>, damage: Int, defender: GameEntityView?,
                                    overrideOrder: Boolean, maySkip: Boolean): Map<CardView?, Int>? {
        // Targets: the blockers in order, then the defending player/planeswalker when trample lets damage through.
        val targets: List<CardView?> = blockers + if (defender != null) listOf(null) else emptyList()
        val items = blockers.map { Prompts.label(it, null) } +
            if (defender != null) listOf(Prompt.Item("${defender.name} (trample)", null)) else emptyList()
        @Suppress("UNCHECKED_CAST")
        val amounts = Prompts.ask(Prompt.Distribute("${attacker.name}: assign $damage combat damage", attacker,
            items, targets.map { damage }, damage, atLeastOne = false, skippable = maySkip)) as List<Int>? ?: return null
        return HashMap(targets.zip(amounts).filter { it.second > 0 }.toMap())
    }

    override fun assignGenericAmount(effectSource: CardView?, target: Map<Any, Int>, amount: Int, atLeastOne: Boolean,
                                     amountLabel: String): Map<Any, Int>? {
        val keys = target.keys.toList()
        @Suppress("UNCHECKED_CAST")
        val amounts = Prompts.ask(Prompt.Distribute("Divide $amount $amountLabel", effectSource,
            keys.map { Prompts.label(it, null) }, keys.map { target[it] ?: amount }, amount, atLeastOne, skippable = false)) as List<Int>?
            ?: return null
        return HashMap(keys.zip(amounts).toMap())
    }

    /**
     * Which steps give the human priority when nothing is on the stack. Forge still stops for
     * anything that needs a decision (attackers, blockers, targets, responses to spells).
     * Stops: your main phases, plus opponents' end steps if [Settings.stopOpponentEnd] is on.
     */
    override fun isUiSetToSkipPhase(playerTurn: PlayerView, phase: PhaseType): Boolean =
        if (isLocalPlayer(playerTurn)) phase != PhaseType.MAIN1 && phase != PhaseType.MAIN2
        else !(phase == PhaseType.END_OF_TURN && Settings.stopOpponentEnd.on.value)

    // Commander has no sideboarding, and Forge's mobile UI never implements this one either.
    override fun sideboard(sideboard: CardPool?, main: CardPool?, message: String?): List<PaperCard> = ArrayList()
    override fun manipulateCardList(title: String?, cards: Iterable<CardView>, manipulable: Iterable<CardView>?,
                                    toTop: Boolean, toBottom: Boolean, toAnywhere: Boolean): List<CardView> = ArrayList(cards.toList())
}
