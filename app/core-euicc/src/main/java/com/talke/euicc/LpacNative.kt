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
 * the native side owns the es10x/es9p flow and calls back into [LpacSession] for
 * every apdu and every es9p post, which is what lets the same libeuicc talk to
 * the phone's sim slot, a usb-c reader, and the sm-dp+ over okhttp.
 *
 * native failures arrive as IllegalStateException with a message written for a
 * person; the repository turns that into [LpaResult.Failed].
 */
object LpacNative {
    private val loadError: Throwable? = runCatching { System.loadLibrary("lpac_jni") }.exceptionOrNull()

    val available: Boolean get() = loadError == null
    val loadFailure: String? get() = loadError?.message

    external fun nativeVersion(): String

    /** json object: eid, freeNvram, installedApplications, sasAccreditation, ... */
    external fun nativeChipInfo(session: LpacSession): String

    /** json array of profile objects */
    external fun nativeProfileList(session: LpacSession): String

    /** "" on success, the failing step and the card's own message otherwise */
    external fun nativeProfileDownload(
        session: LpacSession,
        activationCode: String,
        confirmCode: String?,
        nickname: String?,
    ): String

    external fun nativeProfileEnable(session: LpacSession, iccid: String, enable: Boolean): String

    external fun nativeProfileNickname(session: LpacSession, iccid: String, nickname: String): String

    external fun nativeProfileDelete(session: LpacSession, iccid: String): String
}

interface LpaBackend {
    val name: String
    fun cardInfo(session: LpacSession): CardInfo
    fun profiles(session: LpacSession): List<EuiccProfile>
    fun download(session: LpacSession, activationCode: String, confirmCode: String?, nickname: String?)
    fun setEnabled(session: LpacSession, iccid: String, enabled: Boolean)
    fun rename(session: LpacSession, iccid: String, nickname: String)
    fun delete(session: LpacSession, iccid: String)
}

/** what runs when `liblpac_jni.so` was not built for this abi. */
class StubLpa(private val reason: String) : LpaBackend {
    override val name: String = "unavailable"

    private fun fail(): Nothing = throw LpaException(
        "lpac is not built into this apk ($reason). see app/readme.md for the ndk build.",
    )

    override fun cardInfo(session: LpacSession): CardInfo = fail()
    override fun profiles(session: LpacSession): List<EuiccProfile> = fail()
    override fun download(session: LpacSession, activationCode: String, confirmCode: String?, nickname: String?) = fail()
    override fun setEnabled(session: LpacSession, iccid: String, enabled: Boolean) = fail()
    override fun rename(session: LpacSession, iccid: String, nickname: String) = fail()
    override fun delete(session: LpacSession, iccid: String) = fail()
}

/** the real backend. */
class JniLpa : LpaBackend {
    override val name: String = "lpac-jni"

    override fun cardInfo(session: LpacSession): CardInfo {
        val json = JSONObject(LpacNative.nativeChipInfo(session))
        return CardInfo(
            eid = json.optString("eid"),
            freeNvramKb = json.optInt("freeNvram", 0) / 1024,
            installedApplications = json.optInt("installedApplications", 0),
            sasAccreditation = json.optString("sasAccreditation").takeIf { it.isNotBlank() && it != "null" },
            profileVersion = json.optString("profileVersion").takeIf { it.isNotBlank() && it != "null" },
            firmwareVersion = json.optString("firmwareVersion").takeIf { it.isNotBlank() && it != "null" },
        )
    }

    override fun profiles(session: LpacSession): List<EuiccProfile> {
        val array = JSONArray(LpacNative.nativeProfileList(session))
        return (0 until array.length()).map { index -> parseProfile(array.getJSONObject(index)) }
    }

    /**
     * lpac reports these as strings (`"enabled"`, `"operational"`), not numbers,
     * because it goes through euicc_profilestate2str / euicc_profileclass2str.
     */
    private fun parseProfile(json: JSONObject): EuiccProfile {
        val state = json.optString("profileState", "disabled")
        val klass = json.optString("profileClass", "operational")
        return EuiccProfile(
            iccid = json.optString("iccid"),
            nickname = json.optString("nickname").takeIf { it.isNotBlank() && it != "null" },
            serviceProvider = json.optString("serviceProviderName").takeIf { it.isNotBlank() && it != "null" },
            profileName = json.optString("profileName").takeIf { it.isNotBlank() && it != "null" },
            enabled = state.equals("enabled", ignoreCase = true),
            isTest = klass.equals("test", ignoreCase = true),
            profileClass = klass.ifBlank { "operational" },
        )
    }

    override fun download(session: LpacSession, activationCode: String, confirmCode: String?, nickname: String?) {
        requireOk(LpacNative.nativeProfileDownload(session, activationCode, confirmCode, nickname))
    }

    override fun setEnabled(session: LpacSession, iccid: String, enabled: Boolean) {
        requireOk(LpacNative.nativeProfileEnable(session, iccid, enabled))
    }

    override fun rename(session: LpacSession, iccid: String, nickname: String) {
        requireOk(LpacNative.nativeProfileNickname(session, iccid, nickname))
    }

    override fun delete(session: LpacSession, iccid: String) {
        requireOk(LpacNative.nativeProfileDelete(session, iccid))
    }

    /** the native layer answers with an empty string on success, or the reason. */
    private fun requireOk(result: String) {
        if (result.isNotBlank()) {
            throw LpaException(result.trim())
        }
    }
}
