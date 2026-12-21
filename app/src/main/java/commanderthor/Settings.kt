package commanderthor

import android.content.Context
import android.content.SharedPreferences
import forge.localinstance.properties.ForgePreferences.FPref
import forge.model.FModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Play settings, kept in SharedPreferences and handed to Forge, which reads its own copies live. */
object Settings {
    class Toggle(val key: String, val label: String, val help: String, default: Boolean) {
        private val _on = MutableStateFlow(default)
        val on: StateFlow<Boolean> = _on
        fun set(v: Boolean) { _on.value = v; sp.edit().putBoolean(key, v).apply(); toForge() }
        internal fun load() { _on.value = sp.getBoolean(key, _on.value) }
    }

    private lateinit var sp: SharedPreferences

    val autoPass = Toggle("autoPass", "Auto-pass when I can't respond",
        "Skips priority when you have nothing you could cast or activate.", true)
    val stopOpponentEnd = Toggle("stopOpponentEnd", "Stop at opponents' end steps",
        "A chance to cast instants before your turn, even with an empty stack.", false)
    val fast = Toggle("fast", "Fast mode",
        "No pause between steps and when spells resolve. Harder to follow what the AI does.", false)
    val all = listOf(autoPass, stopOpponentEnd, fast)

    /** Your name in network games; defaults to the device's name. */
    val name = MutableStateFlow("")
    fun setName(v: String) { name.value = v; sp.edit().putString("name", v).apply() }

    /** Hosts you joined, most recent first. */
    val hosts = MutableStateFlow(listOf<String>())
    fun joined(address: String) {
        hosts.value = (listOf(address) + hosts.value.filter { it != address }).take(4)
        sp.edit().putString("hosts", hosts.value.joinToString("\n")).apply()
    }

    fun init(context: Context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        all.forEach { it.load() }
        val device = android.provider.Settings.Global.getString(context.contentResolver, "device_name") ?: android.os.Build.MODEL
        name.value = sp.getString("name", null) ?: device
        hosts.value = sp.getString("hosts", "")!!.split('\n').filter { it.isNotBlank() }
    }

    /** Forge must be initialized; called at game start and on every change. */
    fun toForge() {
        val prefs = runCatching { FModel.getPreferences() }.getOrNull() ?: return
        prefs.setPref(FPref.YIELD_AUTO_PASS_NO_ACTIONS, autoPass.on.value)
        prefs.setPref(FPref.YIELD_SKIP_PHASE_DELAY, fast.on.value)
        prefs.setPref(FPref.YIELD_SKIP_RESOLVE_DELAY, fast.on.value)
        prefs.setPref(FPref.UI_SHOW_ACTIONABLE_HIGHLIGHTS, true) // playable cards lit in the hand (Phase 6)
    }
}
