package com.talke.euicc

import android.content.Context
import android.se.omapi.Channel
import android.se.omapi.SEService
import android.se.omapi.Session
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * the talk-e card in the phone's own sim slot, reached through `android.se.omapi`.
 *
 * this is the path that needs the ara-m signature: a stock android only lets an
 * app open a logical channel on the isd-r if the app's signing certificate hash
 * was burned into the card at the factory.
 */
class OmapiTransport(
    private val context: Context,
    private val defaultAid: ByteArray = ISD_R_AID,
    private val timeoutSeconds: Long = 8,
) : ApduTransport {

    override val name: String = "omapi"

    private var service: SEService? = null
    private var session: Session? = null
    private var channel: Channel? = null
    private var handle: Int = 0
    private var executor: ExecutorService? = null

    override fun transmit(command: ByteArray): ByteArray {
        val open = channel ?: openChannel(defaultAid)
        return try {
            open.transmit(command)
        } catch (error: Exception) {
            throw LpaException("the card stopped answering on the omapi channel", error)
        }
    }

    /**
     * omapi does not expose the channel number (`Channel.getChannelNumber` is
     * hidden), so this returns a small handle instead. lpac puts it in the low
     * nibble of the CLA byte, which the secure element service replaces with
     * the real channel before the apdu reaches the card, so the value only has
     * to be stable and under 16.
     */
    override fun openLogicalChannel(aid: ByteArray): Int {
        if (channel == null) {
            openChannel(aid)
        }
        return handle
    }

    override fun closeLogicalChannel(channelNumber: Int) {
        // omapi owns the channel lifetime: it closes with the session
    }

    private fun openChannel(aid: ByteArray): Channel {
        val ready = service ?: connectService()
        val reader = ready.readers.firstOrNull()
            ?: throw LpaException("this phone reports no secure element readers")
        val openedSession = reader.openSession()
        session = openedSession

        val openedChannel = try {
            openedSession.openLogicalChannel(aid, 0x00.toByte())
        } catch (error: Exception) {
            throw LpaException(
                "the card refused a logical channel. on a stock phone this means the app's signing " +
                    "certificate hash was not burned into the card's ara-m applet.",
                error,
            )
        } ?: throw LpaException("no logical channel was opened")

        channel = openedChannel
        handle = (handle % 15) + 1
        return openedChannel
    }

    private fun connectService(): SEService {
        val latch = CountDownLatch(1)
        // SEService connects itself on construction; the listener fires when the
        // service is up. api 35 wants an executor for that callback.
        val callbackExecutor = Executors.newSingleThreadExecutor()
        val listener = SEService.OnConnectedListener { latch.countDown() }
        val seService = SEService(context, callbackExecutor, listener)
        executor = callbackExecutor

        if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            throw LpaException("the secure element service did not come up in time")
        }
        if (!seService.isConnected) {
            throw LpaException("the secure element service is not connected")
        }
        service = seService
        return seService
    }

    override fun close() {
        runCatching { channel?.close() }
        channel = null
        session = null
        runCatching { service?.shutdown() }
        service = null
        runCatching { executor?.shutdown() }
        executor = null
    }
}
