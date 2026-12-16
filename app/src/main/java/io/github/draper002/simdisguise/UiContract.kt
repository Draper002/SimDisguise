package io.github.draper002.simdisguise

data class SimInfo(
    val id: Int, val slot: Int, val name: String, val country: String, val network: String,
    val ready: Boolean, val defaultData: Boolean, val restoreCountry: String?,
    val spn: String, val configuredName: String?, val operatorNumeric: String,
    val saved: SavedChoice? = null
)

enum class ConnectionStatus { IDLE, SEARCHING, AVAILABLE, UNAVAILABLE }

data class ScreenState(
    val phonePermission: Boolean = false, val paired: Boolean = false,
    val sims: List<SimInfo> = emptyList(), val busy: Boolean = false,
    val message: String = "", val error: Boolean = false,
    val pairingActive: Boolean = false, val pairingBusy: Boolean = false,
    val notificationBlocked: Boolean = false, val connection: ConnectionStatus = ConnectionStatus.IDLE,
    val inAppPairing: Boolean = false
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
    fun openProject()
    fun about()
}
