package com.talke.sync

import android.content.Context
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.telephony.TelephonyManager.CALL_STATE_IDLE
import android.telephony.TelephonyManager.CALL_STATE_OFFHOOK
import android.telephony.TelephonyManager.CALL_STATE_RINGING
import java.util.concurrent.Executors

/**
 * call state for the talk-e subscription only, so the desktop does not pop up
 * for calls on the local sim.
 */
class CallRelay(
    context: Context,
    private val store: SyncStore,
    private val emit: (Envelope) -> Unit,
) {
    private val appContext: Context = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private var registered: Pair<TelephonyManager, TelephonyCallback>? = null

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val telephony = appContext.getSystemService(TelephonyManager::class.java) ?: return
        val subId = resolveSubId(telephony) ?: return
        val bound = runCatching { telephony.createForSubscriptionId(subId) }.getOrNull() ?: return

        val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                val label = when (state) {
                    CALL_STATE_RINGING -> "ringing"
                    CALL_STATE_OFFHOOK -> "offhook"
                    CALL_STATE_IDLE -> "idle"
                    else -> return
                }
                emit(
                    SyncProtocol.call(
                        deviceId = store.deviceId,
                        slot = SimSlot(subId, carrierName(subId), store.talkeNumber.orEmpty()),
                        state = label,
                        number = null,
                    ),
                )
            }
        }

        runCatching { bound.registerTelephonyCallback(executor, callback) }
            .onSuccess { registered = bound to callback }
    }

    fun stop() {
        registered?.let { (telephony, callback) ->
            runCatching { telephony.unregisterTelephonyCallback(callback) }
        }
        registered = null
    }

    private fun resolveSubId(telephony: TelephonyManager): Int? {
        val manager = appContext.getSystemService(android.telephony.SubscriptionManager::class.java)
        val subscriptions = runCatching { manager?.activeSubscriptionInfoList }.getOrNull().orEmpty()
        store.talkeIccid?.let { iccid ->
            subscriptions.firstOrNull { it.iccId == iccid }?.let { return it.subscriptionId }
        }
        val defaultSubId = android.telephony.SubscriptionManager.getDefaultSubscriptionId()
        return subscriptions.firstOrNull { it.subscriptionId != defaultSubId }?.subscriptionId
    }

    private fun carrierName(subId: Int): String {
        val manager = appContext.getSystemService(android.telephony.SubscriptionManager::class.java)
        return runCatching {
            manager?.getActiveSubscriptionInfo(subId)?.carrierName?.toString().orEmpty()
        }.getOrDefault("")
    }
}
