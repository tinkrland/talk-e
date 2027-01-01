package com.talke.telephony

import android.content.Context
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import java.util.concurrent.Executor

/**
 * is wifi calling live on the talk-e slot?
 *
 * the signal is `iwlan`: when the ims stack registers over wifi the data network
 * type for that subscription reports NETWORK_TYPE_IWLAN. that is the same state
 * the spec calls `registration_tech_iwlan`, read through the public api instead
 * of the hidden ims manager.
 */
class VoWifiMonitor(context: Context) {

    private val appContext: Context = context.applicationContext

    fun snapshot(subId: Int): VoWifiState {
        val telephony = appContext.getSystemService(TelephonyManager::class.java)
            ?: return VoWifiState.UNKNOWN
        val bound = runCatching { telephony.createForSubscriptionId(subId) }.getOrNull()
            ?: return VoWifiState.UNKNOWN

        val networkType = runCatching { bound.dataNetworkType }.getOrNull() ?: return VoWifiState.UNKNOWN
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_IWLAN -> VoWifiState.OVER_WIFI
            TelephonyManager.NETWORK_TYPE_UNKNOWN -> VoWifiState.OFFLINE
            else -> VoWifiState.OVER_CELLULAR
        }
    }

    /**
     * watch for changes. returns a handle that unregisters the callback; on api
     * levels without `TelephonyCallback` the caller is expected to poll
     * [snapshot] instead.
     */
    fun observe(subId: Int, executor: Executor, onChange: (VoWifiState) -> Unit): AutoCloseable {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return AutoCloseable { }
        }
        val telephony = appContext.getSystemService(TelephonyManager::class.java)
            ?: return AutoCloseable { }
        val bound = runCatching { telephony.createForSubscriptionId(subId) }.getOrNull()
            ?: return AutoCloseable { }

        val callback = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
            override fun onServiceStateChanged(serviceState: android.telephony.ServiceState) {
                onChange(snapshot(subId))
            }
        }

        return try {
            bound.registerTelephonyCallback(executor, callback)
            AutoCloseable { runCatching { bound.unregisterTelephonyCallback(callback) } }
        } catch (error: Exception) {
            AutoCloseable { }
        }
    }
}

enum class VoWifiState {
    /** ims registered over wifi, calls will go out over the network link */
    OVER_WIFI,

    /** registered on the mobile network only */
    OVER_CELLULAR,

    /** no service on this subscription */
    OFFLINE,

    UNKNOWN,
}
