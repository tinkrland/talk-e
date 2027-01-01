package com.talke.telephony

/**
 * per-carrier behaviour for the two carriers the readme names, plus one extra
 * us option.
 *
 * `voicemailNumber` is deliberately null: the deposit number is carrier and
 * region specific, and guessing it would send calls into a stranger's mailbox.
 * the ui asks the user, or reads it off the carrier's own settings page.
 */
data class CarrierPreset(
    val id: String,
    val name: String,
    val region: String,
    val supports: List<ForwardService>,
    val voicemailNumber: String? = null,
    val helpUrl: String,
)

object CarrierPresets {
    val ALL: List<CarrierPreset> = listOf(
        CarrierPreset(
            id = "tello",
            name = "tello",
            region = "us",
            supports = ForwardService.entries.toList(),
            helpUrl = "https://tello.com/faq",
        ),
        CarrierPreset(
            id = "giffgaff",
            name = "giffgaff",
            region = "gb",
            supports = ForwardService.entries.toList(),
            helpUrl = "https://www.giffgaff.com/help",
        ),
        CarrierPreset(
            id = "ultra_mobile",
            name = "ultra mobile",
            region = "us",
            supports = ForwardService.entries.toList(),
            helpUrl = "https://www.ultramobile.com/help",
        ),
    )

    fun byId(id: String): CarrierPreset? = ALL.firstOrNull { it.id == id }

    fun forRegion(region: String): List<CarrierPreset> = ALL.filter { it.region == region }
}
