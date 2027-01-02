package com.talke.euicc

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * one entry point for the ui: pick a reader, then run card operations against it.
 *
 * every call closes the transport afterwards, because holding a logical channel
 * open on the isd-r while the phone is in a call is a good way to break both.
 */
class EuiccRepository(context: Context) {

    private val appContext: Context = context.applicationContext
    private val usbManager: UsbManager? =
        appContext.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val http: HttpTransport by lazy { OkHttpTransport() }

    val backend: LpaBackend = if (LpacNative.available) {
        JniLpa()
    } else {
        StubLpa(LpacNative.loadFailure ?: "liblpac_jni.so missing")
    }

    val backendName: String get() = backend.name

    /** the readers the ui can offer, including the phone's own sim slot. */
    fun readers(): List<ReaderSummary> {
        val list = mutableListOf(ReaderSummary(id = OMAPI_ID, label = "this phone's sim slot", transport = "omapi"))
        list += usbDevices().map { device ->
            val transport = UsbCcidTransport(usbManager!!, device)
            ReaderSummary(id = device.deviceName, label = transport.displayName, transport = "usb-ccid")
        }
        return list
    }

    fun usbDevices(): List<UsbDevice> = usbManager?.let { UsbCcidTransport.findReaders(it) } ?: emptyList()

    fun hasUsbPermission(device: UsbDevice): Boolean = usbManager?.hasPermission(device) == true

    fun requestUsbPermission(device: UsbDevice, onResult: (Boolean) -> Unit) {
        val manager = usbManager ?: run {
            onResult(false)
            return
        }
        UsbCcidTransport.requestPermission(appContext, manager, device, onResult)
    }

    suspend fun cardInfo(readerId: String): LpaResult<CardInfo> = onCard(readerId) { backend.cardInfo(it) }

    suspend fun profiles(readerId: String): LpaResult<List<EuiccProfile>> = onCard(readerId) { backend.profiles(it) }

    suspend fun download(
        readerId: String,
        rawActivationCode: String,
        nickname: String?,
    ): LpaResult<Unit> = onCard(readerId) { transport ->
        val code = ActivationCode.parse(rawActivationCode)
        backend.download(transport, code.encode(), code.confirmationCode, nickname?.takeIf { it.isNotBlank() })
    }

    suspend fun setEnabled(readerId: String, iccid: String, enabled: Boolean): LpaResult<Unit> =
        onCard(readerId) { backend.setEnabled(it, iccid, enabled) }

    suspend fun rename(readerId: String, iccid: String, nickname: String): LpaResult<Unit> =
        onCard(readerId) { backend.rename(it, iccid, nickname) }

    suspend fun delete(readerId: String, iccid: String): LpaResult<Unit> =
        onCard(readerId) { backend.delete(it, iccid) }

    private suspend fun <T> onCard(readerId: String, block: (LpacSession) -> T): LpaResult<T> =
        withContext(Dispatchers.IO) {
            val transport = try {
                open(readerId)
            } catch (error: Throwable) {
                return@withContext LpaResult.Failed(error.message ?: "could not open the reader", error)
            }
            val session = LpacSession(transport, http)
            try {
                LpaResult.Ok(block(session))
            } catch (error: Throwable) {
                LpaResult.Failed(error.message ?: "the card operation failed", error)
            } finally {
                runCatching { transport.close() }
            }
        }

    private fun open(readerId: String): ApduTransport {
        if (readerId == OMAPI_ID) return OmapiTransport(appContext)
        val manager = usbManager ?: throw LpaException("this phone has no usb host support")
        val device = UsbCcidTransport.findReaders(manager).firstOrNull { it.deviceName == readerId }
            ?: throw LpaException("that reader is no longer plugged in")
        if (!manager.hasPermission(device)) {
            throw LpaException("this app does not have usb permission for that reader yet")
        }
        return UsbCcidTransport(manager, device)
    }

    companion object {
        const val OMAPI_ID: String = "omapi"
    }
}
