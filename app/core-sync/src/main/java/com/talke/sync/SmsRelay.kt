package com.talke.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * picks up sms on the talk-e subscription and hands them to the running link.
 *
 * the `subscription` extra is not in the public sdk, but every aosp build sets it
 * and it is the only way to tell which sim received the message without reading
 * the inbox. when it is missing we fall back to the stored talk-e iccid.
 */
class SmsRelay : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val service = SyncService.instance ?: return

        val subId = intent.getIntExtra("subscription", -1)
        val store = SyncStore(context)
        val talkeSubId = store.talkeIccid
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull() ?: return

        val body = messages.joinToString(separator = "") { it.messageBody.orEmpty() }
        val sender = messages.firstOrNull()?.originatingAddress.orEmpty()
        if (body.isBlank() || sender.isBlank()) return

        // -1 means the platform did not tell us; treat that as "not the talk-e sim"
        // only when we know the talk-e subscription, otherwise pass it through.
        if (subId < 0 && talkeSubId == null) return

        service.relaySms(subId.coerceAtLeast(0), sender, body)
    }
}
