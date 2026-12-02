package org.mifos.identityaccountmapper.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mifos.identityaccountmapper.config.LookupProperties;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mifos.pheeidaccountvalidatorimpl.service.AccountValidationService;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-514 review: a failed account validation was logged as the exception's class name only, so a refused connection,
 * a wrong contact point and a TLS failure (more likely now that trust-all is off) all logged the same line.
 */
@ExtendWith(OutputCaptureExtension.class)
class AccountValidationFailureLogTest {

    private static final String IDENTITY = "0495822412";

    @Test
    void theReasonIsLoggedAndTheIdentityIsNot(CapturedOutput output) {
        AccountLookupService service = serviceWhoseValidatorThrows(new IllegalStateException(
                "AMS account-status call failed: ResourceAccessException caused by SSLHandshakeException: PKIX path building failed"));

        assertThat(service.accountlookupHelper("http://callback", IDENTITY, "MSISDN", identity())).isFalse();

        assertThat(output).contains("Error during account validation for ******2412")
                .contains("SSLHandshakeException: PKIX path building failed").doesNotContain(IDENTITY);
    }

    @Test
    void anIdentityInAnotherValidatorsMessageIsMasked(CapturedOutput output) {
        AccountLookupService service = serviceWhoseValidatorThrows(new RuntimeException("lookup of " + IDENTITY + " timed out"));

        service.accountlookupHelper("http://callback", IDENTITY, "MSISDN", identity());

        assertThat(output).contains("RuntimeException: lookup of ******2412 timed out").doesNotContain(IDENTITY);
    }

    private static IdentityDetails identity() {
        IdentityDetails identity = mock(IdentityDetails.class);
        when(identity.getMasterId()).thenReturn("m1");
        return identity;
    }

    private static AccountLookupService serviceWhoseValidatorThrows(RuntimeException failure) {
        PaymentModalityRepository modalities = mock(PaymentModalityRepository.class);
        when(modalities.findByMasterId("m1")).thenReturn(List.of(new PaymentModalityDetails("m1", "acc-1", "00", "greenbank")));
        AccountValidationService validator = mock(AccountValidationService.class);
        when(validator.validateAccount(any(), any(), any(), any(), any())).thenThrow(failure);
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBean("gsma")).thenReturn(validator);

        AccountLookupService service = new AccountLookupService(mock(MasterRepository.class), modalities, mock(SendCallbackService.class),
                new ObjectMapper(), mock(AccountLookupReadService.class), new LookupProperties(true, "gsma"));
        ReflectionTestUtils.setField(service, "applicationContext", context);
        return service;
    }
}
