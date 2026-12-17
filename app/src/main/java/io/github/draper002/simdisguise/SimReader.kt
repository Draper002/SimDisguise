// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import io.github.draper002.simdisguise.compat.CarrierDisplay
import io.github.draper002.simdisguise.compat.CountryOverrideCoordinator as Country
import java.util.Locale

/** Shared read-only path for foreground refresh and the widget. Call off the main thread. */
@SuppressLint("MissingPermission")
internal fun readSimCards(context: Context): List<SimInfo> {
    if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
        PackageManager.PERMISSION_GRANTED) return emptyList()
    val manager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
    val phone = context.getSystemService(TelephonyManager::class.java) ?: return emptyList()
    val dataId = SubscriptionManager.getDefaultDataSubscriptionId()
    val choices = ChoiceStore(context)
    return manager.activeSubscriptionInfoList.orEmpty().mapNotNull { subscription ->
        val id = subscription.subscriptionId
        val slot = subscription.simSlotIndex
        if (!SubscriptionManager.isValidSubscriptionId(id) || slot < 0) return@mapNotNull null
        val telephony = phone.createForSubscriptionId(id)
        val iso = telephony.simCountryIso.orEmpty().uppercase(Locale.ROOT)
        val operator = telephony.simOperator.orEmpty()
        val restore = Country.restoreTarget(context, id, operator)?.uppercase(Locale.ROOT)
        // A successful null means no enabled name override. A failed call is not a mismatch.
        val configured = runCatching {
            checkNotNull(context.getSystemService(CarrierConfigManager::class.java))
            CarrierDisplay.configuredName(context, id)
        }
        val info = SimInfo(
            id, slot + 1, subscription.carrierName?.toString().orEmpty().ifBlank { "SIM " + (slot + 1) },
            iso, telephony.networkCountryIso.orEmpty().uppercase(Locale.ROOT),
            telephony.simState == TelephonyManager.SIM_STATE_READY &&
                operator.matches(Regex("[0-9]{5,6}")) && iso.isNotEmpty(), id == dataId,
            restore?.takeIf { it != iso || Country.hasSnapshot(context, id) },
            runCatching { telephony.simOperatorName.orEmpty() }.getOrDefault(""),
            configured.getOrNull(), operator, carrierKnown = configured.isSuccess
        )
        info.copy(saved = choices.read(info))
    }.sortedBy { it.slot }
}
