package com.talke.euicc

/**
 * what the card reports about itself.
 *
 * an euicc will tell you how much non-volatile memory is *free* but not the
 * total, so there is no honest percentage to draw.
 */
data class CardInfo(
    val eid: String,
    val freeNvramKb: Int,
    val installedApplications: Int,
    val sasAccreditation: String? = null,
    val profileVersion: String? = null,
    val firmwareVersion: String? = null,
)

/** one downloaded profile. `class` is reserved in kotlin, so it is profileClass. */
data class EuiccProfile(
    val iccid: String,
    val nickname: String? = null,
    val serviceProvider: String? = null,
    val profileName: String? = null,
    val enabled: Boolean = false,
    val isTest: Boolean = false,
    val profileClass: String = "operational",
) {
    val label: String
        get() = nickname?.takeIf { it.isNotBlank() }
            ?: profileName?.takeIf { it.isNotBlank() }
            ?: iccid
}

/** every lpa call can fail on the card, the reader or the network. one shape. */
sealed interface LpaResult<out T> {
    data class Ok<T>(val value: T) : LpaResult<T>
    data class Failed(val message: String, val cause: Throwable? = null) : LpaResult<Nothing>
}

inline fun <T, R> LpaResult<T>.map(transform: (T) -> R): LpaResult<R> = when (this) {
    is LpaResult.Ok -> LpaResult.Ok(transform(value))
    is LpaResult.Failed -> this
}

class LpaException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** a reader the user can pick from. */
data class ReaderSummary(
    val id: String,
    val label: String,
    /** "omapi" for the phone's own sim slot, "usb-ccid" for a plug-in reader */
    val transport: String,
)
