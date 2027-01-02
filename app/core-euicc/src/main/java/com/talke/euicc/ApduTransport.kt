package com.talke.euicc

import java.io.Closeable

/**
 * the card talks apdu, and there are two ways to reach it: the phone's own sim
 * slot through omapi, or a usb-c ccid reader through the usb host api.
 *
 * lpac only needs `transmit`, plus the logical channel it should address. both
 * transports stay interchangeable.
 */
interface ApduTransport : Closeable {
    val name: String

    /** send one command apdu, get back `data || sw1 sw2`. */
    fun transmit(command: ByteArray): ByteArray

    /**
     * open a logical channel to `aid` and return its number, or 0 for the basic
     * channel. lpac puts the number in the CLA byte of every apdu it builds, so
     * this has to match what the transport actually opened.
     */
    fun openLogicalChannel(aid: ByteArray): Int

    fun closeLogicalChannel(channel: Int)

    override fun close()
}

/**
 * the isd-r application id, exactly as lpac uses it (`euicc.c`), which is the
 * one cards actually answer. the zeros variant in the gsma test spec is not it.
 */
val ISD_R_AID: ByteArray = byteArrayOf(
    0xA0.toByte(), 0x00, 0x00, 0x05, 0x59, 0x10, 0x10, 0xFF.toByte(), 0xFF.toByte(),
    0xFF.toByte(), 0xFF.toByte(), 0x89.toByte(), 0x00, 0x00, 0x01, 0x00,
)

fun ByteArray.statusWord(): Int {
    if (size < 2) return -1
    return ((this[size - 2].toInt() and 0xFF) shl 8) or (this[size - 1].toInt() and 0xFF)
}

fun ByteArray.isSuccess(): Boolean {
    val sw = statusWord()
    return sw == 0x9000 || (sw and 0xFF00) == 0x6100
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
