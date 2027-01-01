package com.talke.telephony

import android.content.Context
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/**
 * finding the talk-e sim.
 *
 * never trust a slot index: the card moves between slots, and the phone renumbers
 * subscriptions on reboot. the iccid (or the eid, once the lpa reports it) is the
 * only stable handle, and every telephony call in this module is then bound to
 * that `subscriptionId`.
 */
class TalkeSubscription(context: Context) {

    private val appContext: Context = context.applicationContext
    private val manager: SubscriptionManager? =
        appContext.getSystemService(SubscriptionManager::class.java)
    private val telephony: TelephonyManager? =
        appContext.getSystemService(TelephonyManager::class.java)

    fun active(): List<SubscriptionInfo> =
        runCatching { manager?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())

    fun forSubId(subId: Int): SubscriptionInfo? =
        active().firstOrNull { it.subscriptionId == subId }

    fun forIccid(iccid: String): SubscriptionInfo? {
        if (iccid.isBlank()) return null
        return active().firstOrNull { it.iccId == iccid }
    }

    /**
     * the sim whose iccid matches, or, when nothing is known yet, the subscription
     * that is not the default data/voice sim. returns null rather than guessing
     * when both are equally plausible.
     */
    fun resolve(knownIccid: String?): SubscriptionInfo? {
        knownIccid?.let { known -> forIccid(known)?.let { return it } }
        val all = active()
        if (all.size == 1) return all.first()
        val defaultSubId = SubscriptionManager.getDefaultSubscriptionId()
        return all.firstOrNull { it.subscriptionId != defaultSubId }
    }

    /** is this subscription on wifi calling right now? */
    fun isWifiCalling(subId: Int): Boolean = VoWifiMonitor(appContext).snapshot(subId) == VoWifiState.OVER_WIFI

    fun number(subId: Int): String? =
        runCatching { forSubId(subId)?.number }.getOrNull()?.takeIf { it.isNotBlank() }

    fun carrierName(subId: Int): String =
        runCatching { forSubId(subId)?.carrierName?.toString() }.getOrNull().orEmpty()

    fun hasTelephony(): Boolean = telephony?.isVoiceCapable == true
}
