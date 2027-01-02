package com.talke.euicc

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build

/**
 * a usb-c ccid smart card reader, driven directly over the usb host api.
 *
 * this is the whole reason the desktop app exists in native form, and the reason
 * the phone needs usb host: the ccid class is 0x0B, which the card reader exposes
 * as a vendor interface that only a native transport can frame.
 *
 * the framing is the ccid spec's bulk transfer pair:
 *   host -> reader  PC_to_RDR_XfrBlock        (0x6F)
 *   reader -> host  RDR_to_PC_DataBlock       (0x80)
 * both use the same 10 byte header: type, dwLength, slot, seq, three reserved.
 */
class UsbCcidTransport(
    private val manager: UsbManager,
    private val device: UsbDevice,
) : ApduTransport {

    override val name: String = "usb-ccid:${device.deviceName}"

    private var connection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var endpointIn: UsbEndpoint? = null
    private var endpointOut: UsbEndpoint? = null
    private var sequence: Int = 0
    private var slot: Int = 0

    val displayName: String
        get() = device.productName?.takeIf { it.isNotBlank() }
            ?: "ccid reader ${device.deviceId}"

    override fun transmit(command: ByteArray): ByteArray {
        val open = connection ?: open()
        val out = endpointOut ?: throw LpaException("reader has no bulk out endpoint")
        val input = endpointIn ?: throw LpaException("reader has no bulk in endpoint")

        val frame = buildFrame(PC_TO_RDR_XFR_BLOCK, command)
        val written = open.bulkTransfer(out, frame, frame.size, TRANSFER_TIMEOUT_MS)
        if (written != frame.size) {
            throw LpaException("the reader took $written of ${frame.size} bytes")
        }

        val buffer = ByteArray(READ_BUFFER)
        val read = open.bulkTransfer(input, buffer, buffer.size, TRANSFER_TIMEOUT_MS)
        if (read < HEADER_SIZE) {
            throw LpaException("the reader returned $read bytes, too short to be a ccid block")
        }
        return parseResponse(buffer.copyOf(read))
    }

    /**
     * ccid has no logical channels, so this is the same two apdus lpac's own
     * pc/sc driver sends: manage channel to get one, then select the aid with
     * that channel in the CLA byte. a card that will not give a channel is
     * addressed on the basic channel (0) instead.
     */
    override fun openLogicalChannel(aid: ByteArray): Int {
        val manage = transmit(MANAGE_CHANNEL_OPEN)
        if (manage.size < 3 || manage.statusWord() != 0x9000) return 0

        val channel = manage[0].toInt() and 0x0F
        if (channel == 0) return 0

        val select = ByteArray(5 + aid.size)
        select[0] = channel.toByte()
        select[1] = 0xA4.toByte()
        select[2] = 0x04
        select[3] = 0x00
        select[4] = aid.size.toByte()
        aid.copyInto(select, 5)

        val response = transmit(select)
        if (!response.isSuccess()) {
            closeLogicalChannel(channel)
            return 0
        }
        return channel
    }

    override fun closeLogicalChannel(channel: Int) {
        if (channel == 0) return
        runCatching {
            transmit(byteArrayOf(0x00, 0x70, 0x80.toByte(), channel.toByte(), 0x00))
        }
    }

    private fun open(): UsbDeviceConnection {
        val open = manager.openDevice(device)
            ?: throw LpaException("no permission to open this reader. grant it and try again.")
        val iface = findCcidInterface(device)
            ?: throw LpaException("this device has no ccid (class 0x0b) interface")
        if (!open.claimInterface(iface, true)) {
            open.close()
            throw LpaException("the reader is busy. another app is probably holding the card.")
        }

        for (index in 0 until iface.endpointCount) {
            val endpoint = iface.getEndpoint(index)
            when (endpoint.direction) {
                UsbConstants.USB_DIR_IN -> endpointIn = endpoint
                UsbConstants.USB_DIR_OUT -> endpointOut = endpoint
            }
        }
        if (endpointIn == null || endpointOut == null) {
            open.releaseInterface(iface)
            open.close()
            throw LpaException("the reader does not expose both bulk endpoints")
        }

        connection = open
        usbInterface = iface
        sequence = 0

        // negotiate the card: power on, then pick a protocol
        val atr = buildFrame(PC_TO_RDR_ICC_POWER_ON, byteArrayOf())
        val atrResponse = ByteArray(READ_BUFFER)
        open.bulkTransfer(endpointOut, atr, atr.size, TRANSFER_TIMEOUT_MS)
        val atrRead = open.bulkTransfer(endpointIn!!, atrResponse, atrResponse.size, TRANSFER_TIMEOUT_MS)
        if (atrRead < HEADER_SIZE) {
            close()
            throw LpaException("the reader did not answer a power on request. is a card seated?")
        }
        val status = atrResponse[HEADER_SIZE + lengthOf(atrResponse)]
        if (status.toInt() != 0) {
            close()
            throw LpaException("the card did not power up (ccid status $status)")
        }
        return open
    }

    private fun findCcidInterface(device: UsbDevice): UsbInterface? {
        for (index in 0 until device.interfaceCount) {
            val iface = device.getInterface(index)
            if (iface.interfaceClass == USB_CLASS_CCID) return iface
        }
        return null
    }

    private fun buildFrame(type: Byte, payload: ByteArray): ByteArray {
        val frame = ByteArray(HEADER_SIZE + payload.size)
        frame[0] = type
        val length = payload.size
        frame[1] = (length and 0xFF).toByte()
        frame[2] = ((length shr 8) and 0xFF).toByte()
        frame[3] = ((length shr 16) and 0xFF).toByte()
        frame[4] = ((length shr 24) and 0xFF).toByte()
        frame[5] = slot.toByte()
        frame[6] = (sequence and 0xFF).toByte()
        sequence = (sequence + 1) and 0xFF
        // bytes 7..9 stay zero: they are command specific (level, timeout, ...)
        payload.copyInto(frame, HEADER_SIZE)
        return frame
    }

    private fun parseResponse(buffer: ByteArray): ByteArray {
        val length = lengthOf(buffer)
        if (length + HEADER_SIZE > buffer.size) {
            throw LpaException("ccid block claims $length bytes but only ${buffer.size - HEADER_SIZE} arrived")
        }
        val data = buffer.copyOfRange(HEADER_SIZE, HEADER_SIZE + length)
        // the trailing status byte tells us whether the reader itself was happy;
        // the card's own sw1/sw2 are the last two bytes of `data`
        val statusIndex = HEADER_SIZE + length
        if (statusIndex < buffer.size) {
            val status = buffer[statusIndex].toInt()
            if (status != 0 && status != 0x01) {
                throw LpaException("the reader reported a transport error (status $status)")
            }
        }
        return data
    }

    private fun lengthOf(buffer: ByteArray): Int =
        (buffer[1].toInt() and 0xFF) or
            ((buffer[2].toInt() and 0xFF) shl 8) or
            ((buffer[3].toInt() and 0xFF) shl 16) or
            ((buffer[4].toInt() and 0xFF) shl 24)

    override fun close() {
        connection?.let { open ->
            usbInterface?.let { iface ->
                runCatching { open.bulkTransfer(endpointOut, buildFrame(PC_TO_RDR_ICC_POWER_OFF, byteArrayOf()), HEADER_SIZE, TRANSFER_TIMEOUT_MS) }
                runCatching { open.releaseInterface(iface) }
            }
            runCatching { open.close() }
        }
        connection = null
        usbInterface = null
        endpointIn = null
        endpointOut = null
    }

    companion object {
        const val USB_CLASS_CCID: Int = 0x0B
        private const val HEADER_SIZE = 10
        private const val READ_BUFFER = 512
        private const val TRANSFER_TIMEOUT_MS = 5_000
        private const val PC_TO_RDR_ICC_POWER_ON: Byte = 0x62
        private const val PC_TO_RDR_ICC_POWER_OFF: Byte = 0x63
        private const val PC_TO_RDR_XFR_BLOCK: Byte = 0x6F

        private val MANAGE_CHANNEL_OPEN = byteArrayOf(0x00, 0x70, 0x00, 0x00, 0x01)

        /** every attached device that looks like a smart card reader. */
        fun findReaders(manager: UsbManager): List<UsbDevice> =
            manager.deviceList.values.filter { device ->
                (0 until device.interfaceCount).any { index ->
                    device.getInterface(index).interfaceClass == USB_CLASS_CCID
                }
            }

        /**
         * ask for usb permission. android only shows the dialog once per device,
         * so a reader the user already approved returns immediately.
         */
        fun requestPermission(context: Context, manager: UsbManager, device: UsbDevice, onResult: (Boolean) -> Unit) {
            if (manager.hasPermission(device)) {
                onResult(true)
                return
            }
            val action = "${context.packageName}.USB_PERMISSION"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    if (intent.action != action) return
                    runCatching { receiverContext.unregisterReceiver(this) }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    onResult(granted)
                }
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val intent = Intent(action).setPackage(context.packageName)
            val pending = PendingIntent.getBroadcast(context, 0, intent, flags)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, IntentFilter(action))
            }
            manager.requestPermission(device, pending)
        }
    }
}
