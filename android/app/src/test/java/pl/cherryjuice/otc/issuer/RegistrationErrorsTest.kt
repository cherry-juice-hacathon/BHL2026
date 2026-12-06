package pl.cherryjuice.otc.issuer

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.*
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException

class RegistrationErrorsTest {
    @Test fun distinguishesServerRejectionAndTimeoutWithoutRawDetails() {
        val http=RegistrationErrors.forStep(RegistrationStep.REGISTER,IssuerHttpException(400))
        assertTrue(http.explanation.contains("HTTP 400"))
        assertTrue(http.explanation.contains("nie podał szczegółowej przyczyny"))
        val timeout=RegistrationErrors.forStep(RegistrationStep.CHALLENGE,SocketTimeoutException("private data"))
        assertTrue(timeout.explanation.contains("Przekroczono czas"))
        assertFalse(timeout.explanation.contains("private data"))
    }

    @Test fun reportsActualPolicyReasonsForEachProfile() {
        val failures=linkedMapOf(
            HardwareProfile.STRONGBOX to RegistrationErrors.profileReason(AttestationPolicyException(AttestationPolicyReason.NEW_KEYS_DISABLED)),
            HardwareProfile.TEE to RegistrationErrors.profileReason(UsageLimitException(UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED))
        )
        val message=RegistrationErrors.userMessage(RegistrationErrors.profileFailure(failures))
        assertTrue(message.contains("StrongBox: Emitent nie zezwala"))
        assertTrue(message.contains("TEE: Brak tagu 405"))
        assertFalse(message.contains("Exception"))
    }

    @Test fun unknownExceptionDoesNotExposeRawMessage() {
        val failure=IllegalStateException("raw provider stack and certificate")
        assertFalse(RegistrationErrors.userMessage(failure).contains("raw provider"))
        assertFalse(RegistrationErrors.profileReason(failure).contains("raw provider"))
    }

    @Test(expected=CancellationException::class)
    fun cancellationIsNotConvertedToFailure() {
        RegistrationErrors.forStep(RegistrationStep.REGISTER,CancellationException())
    }
}
