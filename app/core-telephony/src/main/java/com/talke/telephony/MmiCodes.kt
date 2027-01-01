package com.talke.telephony

/**
 * gsm supplementary service codes, 3gpp ts 22.030.
 *
 * the same table exists in the desktop's `talke-core` crate; the two are kept in
 * step by hand because they are seven strings and a test each.
 */
enum class ForwardService(val code: String, val label: String) {
    UNCONDITIONAL("21", "all calls"),
    NO_ANSWER("61", "when unanswered"),
    UNREACHABLE("62", "when unreachable"),
    BUSY("67", "when busy"),
}

object MmiCodes {
    /** `**21*+15550192834#` turns a service on */
    fun enable(service: ForwardService, number: String): String =
        "**${service.code}*${sanitize(number)}#"

    /** `##21#` turns it off */
    fun disable(service: ForwardService): String = "##${service.code}#"

    /** `*#21#` asks the network without changing anything */
    fun query(service: ForwardService): String = "*#${service.code}#"

    /** `##002#` clears every forwarding rule on the subscription */
    const val RESET_ALL: String = "##002#"

    /** mmi needs dial digits and a leading plus, nothing else */
    fun sanitize(number: String): String =
        number.filter { it.isDigit() || it == '+' }

    /** a reply from the network, read the way a person would. */
    fun interpret(reply: String): UssdOutcome {
        val lower = reply.lowercase()
        val failures = listOf(
            "not allowed", "not available", "not supported", "error", "failed",
            "failure", "invalid", "denied", "rejected", "cannot", "unable",
        )
        if (failures.any { lower.contains(it) }) return UssdOutcome.REJECTED

        val successes = listOf(
            "on", "activated", "enabled", "accepted", "successful", "set", "forwarded", "registered",
        )
        if (successes.any { lower.contains(it) }) return UssdOutcome.ACCEPTED

        return UssdOutcome.UNKNOWN
    }
}

enum class UssdOutcome { ACCEPTED, REJECTED, UNKNOWN }
