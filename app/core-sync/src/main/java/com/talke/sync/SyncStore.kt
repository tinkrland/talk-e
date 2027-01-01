package com.talke.sync

import android.content.Context
import java.util.Base64
import java.util.UUID

/**
 * the few facts the link needs to survive a reboot: this phone's device id and
 * long term key, and the one desktop it is paired with.
 *
 * sharedpreferences, not a database: it is five values and there is no query.
 */
class SyncStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("talke_sync", Context.MODE_PRIVATE)

    var deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }
        private set(value) = prefs.edit().putString(KEY_DEVICE_ID, value).apply()

    /** the x25519 seed, base64. generated once, then kept. */
    fun identity(): Pairing.Identity {
        val stored = prefs.getString(KEY_SEED, null)
        if (stored != null) {
            return Pairing.identityFromSeed(Base64.getDecoder().decode(stored))
        }
        val identity = Pairing.generateIdentity()
        prefs.edit().putString(KEY_SEED, Base64.getEncoder().encodeToString(Pairing.seedOf(identity))).apply()
        return identity
    }

    var pairedPublicKey: ByteArray?
        get() = prefs.getString(KEY_PEER_KEY, null)?.let { Base64.getDecoder().decode(it) }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_PEER_KEY) else putString(KEY_PEER_KEY, Base64.getEncoder().encodeToString(value))
            }.apply()
        }

    var pairedName: String?
        get() = prefs.getString(KEY_PEER_NAME, null)
        set(value) = prefs.edit().putString(KEY_PEER_NAME, value).apply()

    var pairedAddress: String?
        get() = prefs.getString(KEY_PEER_ADDRESS, null)
        set(value) = prefs.edit().putString(KEY_PEER_ADDRESS, value).apply()

    var pairedPort: Int
        get() = prefs.getInt(KEY_PEER_PORT, 47820)
        set(value) = prefs.edit().putInt(KEY_PEER_PORT, value).apply()

    /** the iccid of the talk-e sim, so telephony calls bind to the right sub. */
    var talkeIccid: String?
        get() = prefs.getString(KEY_TALKE_ICCID, null)
        set(value) = prefs.edit().putString(KEY_TALKE_ICCID, value).apply()

    /** the talk-e sim's own number, as the carrier reports it. */
    var talkeNumber: String?
        get() = prefs.getString(KEY_TALKE_NUMBER, null)
        set(value) = prefs.edit().putString(KEY_TALKE_NUMBER, value).apply()

    /** the user's chosen voicemail deposit number, once they confirm it. */
    var voicemailNumber: String?
        get() = prefs.getString(KEY_VOICEMAIL, null)
        set(value) = prefs.edit().putString(KEY_VOICEMAIL, value).apply()

    var carrierPreset: String
        get() = prefs.getString(KEY_PRESET, "tello") ?: "tello"
        set(value) = prefs.edit().putString(KEY_PRESET, value).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean(KEY_AUTOSTART, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTOSTART, value).apply()

    fun forget() {
        prefs.edit()
            .remove(KEY_PEER_KEY)
            .remove(KEY_PEER_NAME)
            .remove(KEY_PEER_ADDRESS)
            .remove(KEY_PEER_PORT)
            .apply()
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_SEED = "identity_seed"
        const val KEY_PEER_KEY = "peer_public_key"
        const val KEY_PEER_NAME = "peer_name"
        const val KEY_PEER_ADDRESS = "peer_address"
        const val KEY_PEER_PORT = "peer_port"
        const val KEY_TALKE_ICCID = "talke_iccid"
        const val KEY_TALKE_NUMBER = "talke_number"
        const val KEY_VOICEMAIL = "voicemail_number"
        const val KEY_PRESET = "carrier_preset"
        const val KEY_AUTOSTART = "auto_start"
    }
}
