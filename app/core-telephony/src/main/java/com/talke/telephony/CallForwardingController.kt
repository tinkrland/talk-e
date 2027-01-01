package com.talke.telephony

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * sends mmi strings on one subscription only.
 *
 * `createForSubscriptionId` is the whole trick: the budget android skins that
 * hide secondary-sim call settings still route this correctly, and the local sim
 * keeps its own forwarding untouched.
 */
class CallForwardingController(context: Context) {

    private val appContext: Context = context.applicationContext
    private val telephony: TelephonyManager? =
        appContext.getSystemService(TelephonyManager::class.java)

    suspend fun send(subId: Int, code: String): UssdResult {
        val manager = telephony ?: return UssdResult.Failed("this device has no telephony service")
        val bound = try {
            manager.createForSubscriptionId(subId)
        } catch (error: Exception) {
            return UssdResult.Failed("could not bind to subscription $subId", error)
        }

        return suspendCancellableCoroutine { continuation ->
            val callback = object : TelephonyManager.UssdResponseCallback() {
                override fun onReceiveUssdResponse(
                    telephonyManager: TelephonyManager,
                    request: String,
                    response: CharSequence,
                ) {
                    if (continuation.isActive) {
                        continuation.resume(UssdResult.responded(response.toString()))
                    }
                }

                override fun onReceiveUssdResponseFailed(
                    telephonyManager: TelephonyManager,
                    request: String,
                    failureCode: Int,
                ) {
                    if (continuation.isActive) {
                        continuation.resume(UssdResult.Failed("the network refused the request (code $failureCode)"))
                    }
                }
            }

            try {
                bound.sendUssdRequest(code, callback, Handler(Looper.getMainLooper()))
            } catch (error: SecurityException) {
                continuation.resume(UssdResult.Failed("call forwarding needs the phone permission", error))
            } catch (error: Exception) {
                continuation.resume(UssdResult.Failed(error.message ?: "the ussd request failed", error))
            }
        }
    }

    suspend fun enable(subId: Int, service: ForwardService, number: String): UssdResult =
        send(subId, MmiCodes.enable(service, number))

    suspend fun disable(subId: Int, service: ForwardService): UssdResult =
        send(subId, MmiCodes.disable(service))

    suspend fun resetAll(subId: Int): UssdResult = send(subId, MmiCodes.RESET_ALL)

    suspend fun query(subId: Int, service: ForwardService): UssdResult =
        send(subId, MmiCodes.query(service))
}

sealed interface UssdResult {
    data class Responded(val reply: String, val outcome: UssdOutcome) : UssdResult {
        val accepted: Boolean get() = outcome == UssdOutcome.ACCEPTED
    }

    data class Failed(val message: String, val cause: Throwable? = null) : UssdResult

    companion object {
        fun responded(reply: String): Responded = Responded(reply, MmiCodes.interpret(reply))
    }
}
