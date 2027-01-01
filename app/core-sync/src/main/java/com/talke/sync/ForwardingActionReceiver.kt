package com.talke.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.talke.telephony.CallForwardingController
import com.talke.telephony.ForwardService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * the landing spot for a forwarding request that arrived from the desktop.
 *
 * ussd has to run off the main thread and survive the service's own lifecycle,
 * so the work goes on an application scope.
 */
class ForwardingActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FORWARD) return

        val subId = intent.getIntExtra(EXTRA_SUB_ID, -1)
        val serviceCode = intent.getIntExtra(EXTRA_SERVICE_CODE, -1)
        val number = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        val enabled = intent.getBooleanExtra(EXTRA_ENABLED, true)
        if (subId < 0 || number.isBlank()) return

        val service = ForwardService.entries.firstOrNull { it.code == serviceCode.toString() } ?: return
        val controller = CallForwardingController(context.applicationContext)
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (enabled) controller.enable(subId, service, number) else controller.disable(subId, service)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_FORWARD = "com.talke.sync.action.FORWARD"
        const val EXTRA_SUB_ID = "sub_id"
        const val EXTRA_SERVICE_CODE = "service_code"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_ENABLED = "enabled"
    }
}
