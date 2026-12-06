package pl.cherryjuice.otc.issuer

import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.attestation.UsageLimitException
import pl.cherryjuice.otc.attestation.UsageLimitEvidence
import pl.cherryjuice.otc.attestation.AttestationPolicyException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.io.IOException
import javax.net.ssl.SSLException
import java.security.cert.CertificateException
import java.security.GeneralSecurityException
import java.util.concurrent.CancellationException

internal fun issuerPolicyMessage(code:String?):String?=when(code) {
    "MODEL_NOT_LISTED" -> "Kombinacja modelu, profilu i rodzaju 405 nie znajduje się na liście dopuszczonych urządzeń emitenta."
    "MODEL_NOT_QUALIFIED" -> "Kombinacja modelu, profilu i rodzaju 405 nie ma wymaganej kwalifikacji emitenta."
    "NEW_KEYS_DISABLED" -> "Emitent nie zezwala na nowe klucze dla tej kombinacji profilu i rodzaju 405."
    "MODEL_REVOKED" -> "Wariant urządzenia został odwołany przez emitenta."
    "CERTIFICATE_REVOKED" -> "Certyfikat atestacji został odwołany przez emitenta."
    "ATTESTATION_INVALID" -> "Atestacja urządzenia nie spełnia wymagań emitenta."
    "ATTESTATION_REQUIRED" -> "Wymagana jest aktualna aplikacja z obsługą atestacji przy rejestracji."
    else -> null
}
internal class IssuerHttpException(val status: Int,val policyCode:String?=null) :
    IOException(issuerPolicyMessage(policyCode) ?: ("Issuer HTTP " + status))
internal class RegistrationFailure(val explanation: String, cause: Throwable? = null) : IllegalStateException(explanation, cause)
internal enum class RegistrationStep(val label: String) {
    IDENTITY("Przygotowanie klucza portfela"),
    CHALLENGE("Pobranie wyzwania od emitenta"),
    REGISTER("Rejestracja portfela u emitenta"),
    TRUST("Weryfikacja certyfikatu portfela i pakietu zaufania"),
    STORAGE("Zapis aktywacji portfela")
}

/** Never display raw provider/server exception text, response bodies or stack traces. */
internal object RegistrationErrors {
    fun forStep(step: RegistrationStep, e: Exception): RegistrationFailure {
        if(e is CancellationException) throw e
        if(e is RegistrationFailure) return e
        val reason=when(e) {
            is IssuerHttpException -> issuerPolicyMessage(e.policyCode) ?: when(e.status) {
                400, 422 -> "Emitent odrzucił żądanie (HTTP ${e.status}); serwer nie podał szczegółowej przyczyny."
                401, 403 -> "Emitent odmówił dostępu (HTTP ${e.status})."
                429 -> "Zbyt wiele żądań. Spróbuj ponownie później."
                in 500..599 -> "Błąd serwera emitenta (HTTP ${e.status}). Spróbuj ponownie."
                else -> "Nieoczekiwana odpowiedź emitenta (HTTP ${e.status})."
            }
            is SocketTimeoutException -> "Przekroczono czas oczekiwania na odpowiedź emitenta."
            is UnknownHostException -> "Nie można odnaleźć serwera emitenta. Sprawdź Internet."
            is SSLException -> "Nie udało się potwierdzić bezpiecznego połączenia HTTPS z emitentem."
            is IOException -> if(step==RegistrationStep.CHALLENGE||step==RegistrationStep.REGISTER)
                "Nie udało się połączyć z emitentem. Sprawdź Internet."
                else "Nie udało się odczytać lub zapisać danych."
            else -> when(step) {
                RegistrationStep.IDENTITY -> "Nie można przygotować klucza portfela w Android Keystore."
                RegistrationStep.CHALLENGE -> "Nieprawidłowa odpowiedź z wyzwaniem emitenta."
                RegistrationStep.REGISTER -> "Nieprawidłowa odpowiedź rejestracyjna lub podpis portfela."
                RegistrationStep.TRUST -> "Nieprawidłowy certyfikat portfela, podpis emitenta lub pakiet zaufania."
                RegistrationStep.STORAGE -> "Nie udało się zapisać lub otworzyć portfela."
            }
        }
        return RegistrationFailure(step.label+": "+reason,e)
    }

    fun diagnosticCode(e:Exception,hasProof:Boolean):String=when(e) {
        is AttestationPolicyException -> e.reason.name
        is UsageLimitException -> if(e.evidence==UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED) "MISSING_405" else "INVALID_405"
        else -> if(hasProof) "ATTESTATION_INVALID" else "KEY_GENERATION_FAILED"
    }

    fun profileReason(e: Exception): String {
        if(e is CancellationException) throw e
        if(e is AttestationPolicyException) return e.reason.description
        if(e is UsageLimitException) return when(e.evidence) {
            UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED -> "Brak tagu 405 w atestacji."
            else -> "Nieprawidłowy lub powtórzony tag 405."
        }
        // Exact locally authored messages only; never interpolate arbitrary provider text.
        return when(e.message) {
            "Unpinned root" -> "Korzeń certyfikatu atestacji nie jest zaufany przez emitenta."
            "No Android attestation" -> "Brak atestacji Androida."
            "Software attestation" -> "Klucz nie ma wymaganej atestacji sprzętowej."
            "Secure screen lock required" -> "Wymagana bezpieczna blokada ekranu."
            "Ambiguous authorization" -> "Powtórzone tagi autoryzacji."
            "Verified boot required" -> "Bootloader odblokowany lub brak Verified Boot."
            "OS patch below minimum" -> "Zbyt stare poprawki bezpieczeństwa Androida."
            "Vendor patch below minimum", "Boot patch below minimum" -> "Zbyt stare poprawki bezpieczeństwa urządzenia."
            "Revoked attestation certificate" -> "Certyfikat atestacji został odwołany."
            "Unexpected key security level or authentication" -> "Nieprawidłowy poziom zabezpieczeń lub brak autoryzacji klucza."
            "Attestation certificate validity" -> "Certyfikat atestacji jest nieważny czasowo."
            else -> when {
                e.javaClass.simpleName=="StrongBoxUnavailableException" -> "StrongBox niedostępny."
                e is CertificateException || e is java.security.cert.CertPathValidatorException -> "Nieprawidłowy łańcuch certyfikatów atestacji."
                e is GeneralSecurityException || e is java.security.ProviderException -> "Android Keystore nie może utworzyć wymaganego klucza."
                else -> "Atestacja klucza nie spełnia wymagań emitenta."
            }
        }
    }

    fun profileFailure(failures: Map<HardwareProfile,String>): RegistrationFailure {
        val details=failures.entries.joinToString("\n") { (profile,reason) ->
            (if(profile==HardwareProfile.STRONGBOX)"StrongBox" else "TEE")+": "+reason
        }
        return RegistrationFailure("Telefon nie spełnia polityki bezpieczeństwa emitenta."+
            if(details.isEmpty()) "" else "\n"+details)
    }

    fun userMessage(e: Exception): String {
        if(e is CancellationException) throw e
        return "Rejestracja nieudana. "+(if(e is RegistrationFailure)e.explanation
            else "Nie udało się aktywować portfela. Spróbuj ponownie.")
    }
}

internal inline fun <T> registrationStep(step: RegistrationStep, block: () -> T): T =
    try { block() } catch(e: Exception) { throw RegistrationErrors.forStep(step,e) }
