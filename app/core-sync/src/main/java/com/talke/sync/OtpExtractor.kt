package com.talke.sync

/**
 * the same scoring as `talke-core/src/otp.rs`, kept in step by hand: a wrong
 * clipboard overwrite is worse than a missed auto-copy, so the thresholds are
 * deliberately conservative.
 */
object OtpExtractor {

    private val KEYWORDS = listOf(
        "otp", "o.t.p", "one-time", "one time", "onetime", "verification", "verify",
        "code", "passcode", "password", "pin", "token", "2fa", "auth", "security",
        "confirm", "do not share",
    )

    private const val WINDOW_BEFORE = 48
    private const val WINDOW_AFTER = 64

    private val SPACED = Regex("""\d{3}[-\u2013 ]\d{3}""")
    private val DIGITS = Regex("""\d+""")

    fun extract(body: String): String? {
        val candidates = candidates(body)
        val best = candidates.maxByOrNull { it.score } ?: return null
        return if (best.score >= 2) best.digits else null
    }

    data class Candidate(val digits: String, val score: Int)

    fun candidates(body: String): List<Candidate> {
        val lower = body.lowercase()
        val out = mutableListOf<Candidate>()
        val consumed = mutableListOf<IntRange>()

        for (match in SPACED.findAll(body)) {
            val start = match.range.first
            val end = match.range.last + 1
            if (touchesDigit(body, start, end)) continue
            val digits = match.value.filter { it.isDigit() }
            consumed += start until end
            out += score(lower, body, digits, start)
        }

        for (match in DIGITS.findAll(body)) {
            val start = match.range.first
            val end = match.range.last + 1
            val length = end - start
            if (length !in 4..8) continue
            if (consumed.any { start < it.last + 1 && end > it.first }) continue
            out += score(lower, body, match.value, start)
        }

        return out
    }

    private fun touchesDigit(body: String, start: Int, end: Int): Boolean {
        val before = body.getOrNull(start - 1)?.isDigit() ?: false
        val after = body.getOrNull(end)?.isDigit() ?: false
        return before || after
    }

    private fun score(lower: String, original: String, digits: String, start: Int): Candidate {
        var score = 2

        val before = lower.substring(maxOf(0, start - WINDOW_BEFORE), start.coerceAtMost(lower.length))
        val afterEnd = minOf(lower.length, start + digits.length + WINDOW_AFTER)
        val after = lower.substring(start.coerceAtMost(lower.length), afterEnd)
        if (KEYWORDS.any { before.contains(it) || after.contains(it) }) score += 10

        when (original.getOrNull(start - 1)) {
            '+' -> score -= 12
            '$', '\u20b9', '\u20ac', '\u00a3' -> score -= 8
        }

        val looksLikeYear = digits.length == 4 && (digits.startsWith("19") || digits.startsWith("20"))
        val looksLikeDate = digits.length == 8 &&
            (digits.startsWith("19") || digits.startsWith("20")) &&
            digits.substring(4, 6).toIntOrNull()?.let { it in 1..12 } == true
        if (looksLikeYear) score -= 10
        if (looksLikeDate) score -= 12

        score += when (digits.length) {
            6, 8 -> 1
            4 -> -1
            else -> 0
        }

        return Candidate(digits, score)
    }
}
