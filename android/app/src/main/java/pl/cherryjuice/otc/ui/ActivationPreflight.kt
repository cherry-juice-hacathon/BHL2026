package pl.cherryjuice.otc.ui

import pl.cherryjuice.otc.attestation.HardwareProfile

/** Local eligibility hints, not hardware qualification or proof of enforcement. */
internal data class ActivationPreflight(
    val online: Boolean,
    val secureLock: Boolean,
    val singleUse: Boolean,
    val limitedUse: Boolean,
    val strongBox: Boolean
) {
    val hasUsageHint: Boolean get() = singleUse || limitedUse

    fun failure(profile: HardwareProfile): String? = when {
        !online -> "Połącz się z Internetem"
        !secureLock -> "Ustaw bezpieczną blokadę ekranu"
        !hasUsageHint -> "Brak lokalnej flagi sprzętowego limitu użyć"
        profile == HardwareProfile.STRONGBOX && !strongBox -> "StrongBox niedostępny"
        else -> null
    }
}
