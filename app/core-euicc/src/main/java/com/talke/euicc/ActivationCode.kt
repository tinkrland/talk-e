package com.talke.euicc

/**
 * the `LPA:1$sm-dp+$matching-id` string a carrier emails, or that sits behind
 * the qr code on their website.
 *
 * format (gsma sgp.22): `LPA:<version>$<smdp-address>$<matching-id>[$<oid>[$<confirm>]]`
 */
data class ActivationCode(
    val version: String,
    val smdpAddress: String,
    val matchingId: String,
    val oid: String? = null,
    val confirmationCode: String? = null,
) {
    fun encode(): String {
        val parts = mutableListOf("LPA:$version", smdpAddress, matchingId)
        if (!oid.isNullOrBlank()) parts.add(oid)
        if (!confirmationCode.isNullOrBlank()) parts.add(confirmationCode)
        return parts.joinToString("$")
    }

    companion object {
        /**
         * accept what people actually paste: the full code, a bare
         * `smdp$matching-id` pair, or the code with the `LPA:1$` prefix dropped.
         */
        fun parse(raw: String): ActivationCode {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) throw LpaException("paste the activation code from your carrier")

            val withoutPrefix = when {
                trimmed.startsWith("LPA:", ignoreCase = true) -> trimmed.substring(4)
                else -> trimmed
            }
            if (withoutPrefix.startsWith("http", ignoreCase = true)) {
                throw LpaException("that is a link, not an activation code. look for the LPA:1\$ string.")
            }

            val parts = withoutPrefix.split("$").map { it.trim() }
            if (parts.size < 3) {
                throw LpaException("an activation code needs a version, an sm-dp+ address and a matching id")
            }
            val version = parts[0].ifBlank { "1" }
            val smdp = parts[1]
            val matching = parts[2]
            if (smdp.isBlank() || matching.isBlank()) {
                throw LpaException("the sm-dp+ address and matching id cannot be blank")
            }
            return ActivationCode(
                version = version,
                smdpAddress = smdp,
                matchingId = matching,
                oid = parts.getOrNull(3)?.takeIf { it.isNotBlank() },
                confirmationCode = parts.getOrNull(4)?.takeIf { it.isNotBlank() },
            )
        }
    }
}
