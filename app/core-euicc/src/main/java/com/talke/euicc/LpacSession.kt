package com.talke.euicc

/**
 * one card conversation, handed to the jni layer.
 *
 * the native code calls back into exactly these five methods: apdu in, apdu out,
 * the logical channel, and the http post that es9p needs. that is the whole
 * surface libeuicc touches, which is why the same code works over omapi and
 * over a usb-c reader.
 */
class LpacSession(
    private val apdu: ApduTransport,
    private val http: HttpTransport,
) {
    @Suppress("unused") // called from jni
    fun transmit(command: ByteArray): ByteArray = apdu.transmit(command)

    @Suppress("unused") // called from jni
    fun openLogicalChannel(aid: ByteArray): Int = apdu.openLogicalChannel(aid)

    @Suppress("unused") // called from jni
    fun closeLogicalChannel(channel: Int) {
        apdu.closeLogicalChannel(channel)
    }

    /** `statusOut[0]` receives the http status; the return value is the body. */
    @Suppress("unused") // called from jni
    fun httpTransmit(url: String, headers: Array<String>, body: ByteArray, statusOut: IntArray): ByteArray {
        val response = http.post(url, headers.toList(), body)
        statusOut[0] = response.status
        return response.body
    }

    val transportName: String get() = apdu.name
}
