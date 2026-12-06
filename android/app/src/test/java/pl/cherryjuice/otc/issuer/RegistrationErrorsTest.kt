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

    @Test fun structuredIssuerPolicyCodesHaveSafeSpecificMessages() {
        val codes=listOf("MODEL_NOT_LISTED","MODEL_NOT_QUALIFIED","NEW_KEYS_DISABLED","MODEL_REVOKED",
            "CERTIFICATE_REVOKED","ATTESTATION_INVALID","ATTESTATION_REQUIRED")
        val messages=codes.map { code ->
            val e=IssuerHttpException(400,code)
            assertFalse(e.message!!.contains("HTTP 400"))
            assertTrue(RegistrationErrors.forStep(RegistrationStep.REGISTER,e).explanation.contains(e.message!!))
            e.message
        }
        assertEquals(codes.size,messages.toSet().size)
        assertEquals("Issuer HTTP 400",IssuerHttpException(400,"unknown-private-data").message)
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
