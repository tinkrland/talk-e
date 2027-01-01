package com.talke.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive

/**
 * keeps the link up while the app is not in the foreground.
 *
 * it is a foreground service on purpose: android kills background sockets, and
 * the whole promise is "your 2fa codes arrive on the laptop". the notification
 * says so, and there is no way to run it silently.
 */
class SyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var store: SyncStore
    private var client: SyncClient? = null
    private var callRelay: CallRelay? = null
    private var reconnect: Job? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = SyncStore(this)
        createChannel()
        startForeground(NOTIFICATION_ID, notification("waiting for the desktop"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdown()
                return START_NOT_STICKY
            }

            else -> {
                connect()
            }
        }
        return START_STICKY
    }

    private fun connect() {
        val address = store.pairedAddress
        val port = store.pairedPort
        if (address.isNullOrBlank()) {
            notify("no desktop paired yet")
            return
        }

        val newClient = SyncClient(store) { event ->
            when (event) {
                is SyncEvent.Paired -> {
                    store.pairedName = event.deviceName
                    notify("linked to ${event.deviceName}")
                    callRelay?.stop()
                    callRelay = CallRelay(this, store) { envelope -> newClientSend(envelope) }.also { it.start() }
                }

                is SyncEvent.Failed -> {
                    notify("link down: ${event.message}")
                    scheduleReconnect()
                }

                SyncEvent.Closed -> scheduleReconnect()

                is SyncEvent.Received -> handleIncoming(event.envelope)

                SyncEvent.Opening -> Unit
            }
        }

        client?.close()
        client = newClient
        newClient.connect(address, port)
    }

    private fun newClientSend(envelope: Envelope) {
        client?.send(envelope)
    }

    private fun scheduleReconnect() {
        if (reconnect?.isActive == true) return
        reconnect = scope.launch {
            delay(5_000)
            if (store.pairedAddress != null) connect()
        }
    }

    /**
     * the desktop can ask the phone to change forwarding, which is how the call
     * pop-up's "send to voicemail" button works.
     */
    private fun handleIncoming(envelope: Envelope) {
        if (envelope.type != "forward_request") return
        val payload: JsonObject = envelope.payload ?: return
        val service = payload["service"]?.jsonPrimitive?.content ?: return
        val number = payload["number"]?.jsonPrimitive?.content ?: return
        val enabled = runCatching { payload["enabled"]?.jsonPrimitive?.boolean }.getOrNull() ?: return

        val target = service.toIntOrNull()
        if (target == null) {
            // the desktop sends the mmi service code ("21", "61", ...)
            return
        }
        val request = Intent(this, ForwardingActionReceiver::class.java).apply {
            action = ForwardingActionReceiver.ACTION_FORWARD
            putExtra(ForwardingActionReceiver.EXTRA_SUB_ID, envelope.simSlot.subId)
            putExtra(ForwardingActionReceiver.EXTRA_SERVICE_CODE, target)
            putExtra(ForwardingActionReceiver.EXTRA_NUMBER, number)
            putExtra(ForwardingActionReceiver.EXTRA_ENABLED, enabled)
        }
        sendBroadcast(request)
    }

    /** called by [SmsRelay] for every sms on the talk-e subscription. */
    fun relaySms(subId: Int, sender: String, body: String) {
        val otp = OtpExtractor.extract(body)
        val envelope = SyncProtocol.sms(
            deviceId = store.deviceId,
            slot = SimSlot(
                subId = subId,
                carrier = carrierName(subId),
                number = store.talkeNumber.orEmpty(),
            ),
            sender = sender,
            body = body,
            otp = otp,
        )
        client?.send(envelope)
    }

    fun relayCall(subId: Int, state: String, number: String?) {
        val envelope = SyncProtocol.call(
            deviceId = store.deviceId,
            slot = SimSlot(subId, carrierName(subId), store.talkeNumber.orEmpty()),
            state = state,
            number = number,
        )
        client?.send(envelope)
    }

    private fun carrierName(subId: Int): String {
        val manager = getSystemService(android.telephony.SubscriptionManager::class.java)
        return runCatching {
            manager?.getActiveSubscriptionInfo(subId)?.carrierName?.toString().orEmpty()
        }.getOrDefault("")
    }

    private fun notify(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("talk-e phone link")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, "phone link", NotificationManager.IMPORTANCE_LOW).apply {
            description = "keeps the local bridge to your desktop running"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun shutdown() {
        reconnect?.cancel()
        callRelay?.stop()
        callRelay = null
        client?.close()
        client = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "talke_sync"
        private const val NOTIFICATION_ID = 4310

        const val ACTION_START = "com.talke.sync.action.START"
        const val ACTION_STOP = "com.talke.sync.action.STOP"

        @Volatile
        var instance: SyncService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, SyncService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SyncService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}
