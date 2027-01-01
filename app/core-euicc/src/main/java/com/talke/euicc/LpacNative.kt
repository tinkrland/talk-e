package com.talke.euicc

import org.json.JSONArray
import org.json.JSONObject

/**
 * the lpac boundary on android.
 *
 * lpac is lgpl-2.1, so it is linked as a shared library through this thin jni
 * shim rather than compiled into the app: `System.loadLibrary` counts as dynamic
 * linking, and the ui stays free to be proprietary (spec section 1).
 *
 * the native side owns the es10x/es9p flow and calls back into [ApduBridge] for
 * every apdu, which is what lets the same code talk to the phone's sim slot or
 * to a usb-c reader.
 */
object LpacNative {
    private val loadError: Throwable? = runCatching { System.loadLibrary("lpac_jni") }.exceptionOrNull()

    val available: Boolean get() = loadError == null
    val loadFailure: String? get() = loadError?.message

    external fun version(): String

    /** json object with eid, freeNvram, totalNvram, sasAccreditation */
    external fun chipInfo(apdu: ApduBridge): String

    /** json array of profile objects */
    external fun profileList(apdu: ApduBridge): String

    external fun profileDownload(apdu: ApduBridge, activationCode: String, confirmCode: String?, nickname: String?): String

    external fun profileEnable(apdu: ApduBridge, iccid: String, enable: Boolean): String

    external fun profileNickname(apdu: ApduBridge, iccid: String, nickname: String): String

    external fun profileDelete(apdu: ApduBridge, iccid: String): String
}

/** the only thing the native layer may call: one apdu in, one response out. */
class ApduBridge(private val transport: ApduTransport) {
    @Suppress("unused") // called from jni
    fun transmit(command: ByteArray): ByteArray = transport.transmit(command)
}

interface LpaBackend {
    val name: String
    fun cardInfo(transport: ApduTransport): CardInfo
    fun profiles(transport: ApduTransport): List<EuiccProfile>
    fun download(transport: ApduTransport, activationCode: String, confirmCode: String?, nickname: String?)
    fun setEnabled(transport: ApduTransport, iccid: String, enabled: Boolean)
    fun rename(transport: ApduTransport, iccid: String, nickname: String)
    fun delete(transport: ApduTransport, iccid: String)
}

/** what runs when `liblpac_jni.so` was not built for this abi. */
class StubLpa(private val reason: String) : LpaBackend {
    override val name: String = "unavailable"

    private fun fail(): Nothing = throw LpaException(
        "lpac is not built into this apk ($reason). see core-euicc/readme.md for the ndk build.",
    )

    override fun cardInfo(transport: ApduTransport): CardInfo = fail()
    override fun profiles(transport: ApduTransport): List<EuiccProfile> = fail()
    override fun download(transport: ApduTransport, activationCode: String, confirmCode: String?, nickname: String?) = fail()
    override fun setEnabled(transport: ApduTransport, iccid: String, enabled: Boolean) = fail()
    override fun rename(transport: ApduTransport, iccid: String, nickname: String) = fail()
    override fun delete(transport: ApduTransport, iccid: String) = fail()
}

/** the real backend. */
class JniLpa : LpaBackend {
    override val name: String = "lpac-jni"

    override fun cardInfo(transport: ApduTransport): CardInfo {
        val raw = LpacNative.chipInfo(ApduBridge(transport))
        val json = JSONObject(raw)
        return CardInfo(
            eid = json.optString("eid"),
            freeNvramKb = json.optInt("freeNvram", 0),
            totalNvramKb = json.optInt("totalNvram", 0),
            sasAccreditation = json.optString("sasAccreditation").takeIf { it.isNotBlank() && it != "null" },
        )
    }

    override fun profiles(transport: ApduTransport): List<EuiccProfile> {
        val raw = LpacNative.profileList(ApduBridge(transport))
        val array = JSONArray(raw)
        return (0 until array.length()).map { index -> parseProfile(array.getJSONObject(index)) }
    }

    private fun parseProfile(json: JSONObject): EuiccProfile {
        val state = json.optInt("profileState", 1)
        val klass = when (json.optInt("profileClass", 2)) {
            0 -> "test"
            1 -> "provisioning"
            else -> "operational"
        }
        return EuiccProfile(
            iccid = json.optString("iccid"),
            nickname = json.optString("nickname").takeIf { it.isNotBlank() && it != "null" },
            serviceProvider = json.optString("serviceProviderName").takeIf { it.isNotBlank() && it != "null" },
            profileName = json.optString("profileName").takeIf { it.isNotBlank() && it != "null" },
            enabled = state == 0,
            isTest = klass == "test",
            profileClass = klass,
        )
    }

    override fun download(transport: ApduTransport, activationCode: String, confirmCode: String?, nickname: String?) {
        val result = LpacNative.profileDownload(ApduBridge(transport), activationCode, confirmCode, nickname)
        requireOk(result)
    }

    override fun setEnabled(transport: ApduTransport, iccid: String, enabled: Boolean) {
        requireOk(LpacNative.profileEnable(ApduBridge(transport), iccid, enabled))
    }

    override fun rename(transport: ApduTransport, iccid: String, nickname: String) {
        requireOk(LpacNative.profileNickname(ApduBridge(transport), iccid, nickname))
    }

    override fun delete(transport: ApduTransport, iccid: String) {
        requireOk(LpacNative.profileDelete(ApduBridge(transport), iccid))
    }

    /** the native layer answers with an empty string on success, or the reason. */
    private fun requireOk(result: String) {
        if (result.isNotBlank() && !result.startsWith("ok")) {
            throw LpaException(result.trim())
        }
    }
}
