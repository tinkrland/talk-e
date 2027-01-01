package com.talke.euicc

import java.io.Closeable

/**
 * the card talks apdu, and there are two ways to reach it: the phone's own sim
 * slot through omapi, or a usb-c ccid reader through the usb host api.
 *
 * lpac only needs `transmit`, so both transports stay interchangeable.
 */
interface ApduTransport : Closeable {
    val name: String

    /** send one command apdu, get back `data || sw1 sw2`. */
    fun transmit(command: ByteArray): ByteArray

    override fun close()
}

/** the isd-r application id: the euicc's management entry point. */
val ISD_R_AID: ByteArray = byteArrayOf(
    0xA0.toByte(), 0x00, 0x00, 0x05, 0x59, 0x10, 0x10, 0x00,
    0x00, 0x00, 0x00, 0x89.toByte(), 0x00, 0x00, 0x00, 0x00,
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
