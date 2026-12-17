package io.github.draper002.simdisguise

data class SimInfo(
    val id: Int, val slot: Int, val name: String, val country: String, val network: String,
    val ready: Boolean, val defaultData: Boolean, val restoreCountry: String?,
    val spn: String, val configuredName: String?, val operatorNumeric: String,
    val saved: SavedChoice? = null, val carrierKnown: Boolean = configuredName != null
)

data class Profile(val id: String, val name: String, val choice: SavedChoice)

data class HistoryEntry(val time: Long, val slot: Int, val action: String, val detail: String, val success: Boolean)

enum class ConnectionStatus { IDLE, SEARCHING, AVAILABLE, UNAVAILABLE }

data class ScreenState(
    val phonePermission: Boolean = false, val paired: Boolean = false,
    val sims: List<SimInfo> = emptyList(), val busy: Boolean = false,
    val message: String = "", val error: Boolean = false,
    val pairingActive: Boolean = false, val pairingBusy: Boolean = false,
    val notificationBlocked: Boolean = false, val connection: ConnectionStatus = ConnectionStatus.IDLE,
    val inAppPairing: Boolean = false,
    val profiles: List<Profile> = emptyList(), val history: List<HistoryEntry> = emptyList()
)

interface Actions {
    fun requestPhone()
    fun startNotificationPairing()
    fun stopNotificationPairing()
    fun openNotificationSettings()
    fun openSettings()
    fun watchPairing(enabled: Boolean)
    fun retryDiscovery()
    fun pair(code: String)
    fun forget()
    fun refresh()
    fun save(sim: SimInfo, choice: SavedChoice, applyNow: Boolean)
    fun restore(sim: SimInfo)
    fun addProfile(name: String, choice: SavedChoice)
    fun deleteProfile(id: String)
    fun clearHistory()
    fun applyBatch(choices: Map<SimInfo, SavedChoice>)
    fun restoreBatch(cards: List<SimInfo>)
    fun openProject()
    fun about()
}
