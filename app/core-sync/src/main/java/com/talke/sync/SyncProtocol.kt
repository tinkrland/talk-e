package com.talke.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * the local p2p envelope, spec section 4. the desktop's `talke-core` crate owns
 * the canonical shape; this file mirrors it byte for byte.
 */
const val PROTOCOL_VERSION: Int = 1
const val SYNC_SERVICE_TYPE: String = "_talke-sync._tcp."

@Serializable
data class SimSlot(
    @SerialName("sub_id") val subId: Int,
    val carrier: String,
    val number: String,
)

@Serializable
data class Envelope(
    val version: Int = PROTOCOL_VERSION,
    @SerialName("device_id") val deviceId: String,
    val timestamp: Long,
    val type: String,
    @SerialName("sim_slot") val simSlot: SimSlot,
    val payload: JsonObject? = null,
)

@Serializable
data class SmsPayload(
    val sender: String,
    val body: String,
    @SerialName("extracted_otp") val extractedOtp: String? = null,
)

@Serializable
data class CallPayload(
    val state: String,
    val number: String? = null,
    val contact: String? = null,
)

@Serializable
data class ForwardRequestPayload(
    val service: String,
    val number: String,
    val enabled: Boolean,
)

@Serializable
data class Hello(
    val role: String = "android",
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_name") val deviceName: String,
    @SerialName("public_key") val publicKey: String,
    val fingerprint: String,
)

@Serializable
data class Welcome(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_name") val deviceName: String,
    @SerialName("public_key") val publicKey: String,
    val fingerprint: String,
    val session: String,
)

object SyncProtocol {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun sms(deviceId: String, slot: SimSlot, sender: String, body: String, otp: String?): Envelope {
        val payload = SmsPayload(sender = sender, body = body, extractedOtp = otp)
        return Envelope(
            deviceId = deviceId,
            timestamp = System.currentTimeMillis() / 1000,
            type = "sms_received",
            simSlot = slot,
            payload = json.encodeToJsonElement(SmsPayload.serializer(), payload) as JsonObject,
        )
    }

    fun call(deviceId: String, slot: SimSlot, state: String, number: String?): Envelope {
        val payload = CallPayload(state = state, number = number)
        return Envelope(
            deviceId = deviceId,
            timestamp = System.currentTimeMillis() / 1000,
            type = "call_state",
            simSlot = slot,
            payload = json.encodeToJsonElement(CallPayload.serializer(), payload) as JsonObject,
        )
    }

    fun encode(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)

    fun decode(raw: String): Envelope = json.decodeFromString(Envelope.serializer(), raw)
}
