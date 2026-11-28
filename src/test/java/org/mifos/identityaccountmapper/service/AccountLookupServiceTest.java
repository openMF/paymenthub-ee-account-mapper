package org.mifos.identityaccountmapper.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.config.LookupProperties;
import org.mifos.identityaccountmapper.data.AccountLookupResponseDTO;
import org.mifos.identityaccountmapper.data.BeneficiaryDTO;
import org.mifos.identityaccountmapper.data.PaymentModalityDTO;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-505: every lookup calls back, with the requestId, also when it fails. PHEE-506: the single lookup honours
 * account_validation_enabled, as the batch lookup did.
 */
class AccountLookupServiceTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 1, 0, 0);

    private static final String CALLBACK = "http://callback.example/lookup";
    private static final String INSTITUTION = "tenant-a";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MasterRepository masterRepository = mock(MasterRepository.class);
    private final PaymentModalityRepository paymentModalityRepository = mock(PaymentModalityRepository.class);
    private final SendCallbackService sendCallbackService = mock(SendCallbackService.class);
    private final AccountLookupReadService readService = mock(AccountLookupReadService.class);
    private final ApplicationContext applicationContext = mock(ApplicationContext.class);

    @BeforeEach
    void callbacksSucceed() {
        when(sendCallbackService.sendCallback(anyString(), anyString())).thenReturn(true);
    }

    private AccountLookupService service(boolean validationEnabled) {
        AccountLookupService service = new AccountLookupService(masterRepository, paymentModalityRepository, sendCallbackService,
                objectMapper, readService, new LookupProperties(validationEnabled, "validator"));
        ReflectionTestUtils.setField(service, "applicationContext", applicationContext);
        return service;
    }

    private JsonNode callback() throws Exception {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(sendCallbackService).sendCallback(body.capture(), eq(CALLBACK));
        return objectMapper.readTree(body.getValue());
    }

    private void registered(String payee, String masterId) {
        when(masterRepository.findByPayeeIdentityAndRegisteringInstitutionId(payee, INSTITUTION))
                .thenReturn(Optional.of(new IdentityDetails(masterId, INSTITUTION, CREATED, payee)));
        when(paymentModalityRepository.findByMasterId(masterId))
                .thenReturn(List.of(new PaymentModalityDetails(masterId, "acc-" + payee, "00", "bank-a")));
    }

    @Test
    void anUnknownPayeeGetsAFailedLookupCallbackWithTheRequestId() throws Exception {
        when(masterRepository.findByPayeeIdentityAndRegisteringInstitutionId("nobody", INSTITUTION)).thenReturn(Optional.empty());

        service(true).accountLookup(CALLBACK, "nobody", "00", "req-1", INSTITUTION);

        JsonNode callback = callback();
        assertThat(callback.get("requestId").asText()).isEqualTo("req-1");
        assertThat(callback.get("payeeIdentity").asText()).isEqualTo("nobody");
        assertThat(callback.get("paymentModalityList")).isEmpty();
        assertThat(callback.get("isValidated").asBoolean()).isFalse();
    }

    @Test
    void aFailureWhileLookingUpStillCallsBack() throws Exception {
        when(masterRepository.findByPayeeIdentityAndRegisteringInstitutionId(anyString(), anyString()))
                .thenThrow(new IllegalStateException("two rows"));

        service(true).accountLookup(CALLBACK, "payee", "00", "req-2", INSTITUTION);

        assertThat(callback().get("requestId").asText()).isEqualTo("req-2");
    }

    @Test
    void withValidationOffTheSingleLookupDoesNotCallTheValidator() throws Exception {
        registered("payee", "m1");
        when(readService.lookup(eq("payee"), eq(CALLBACK), eq("req-3"), eq(INSTITUTION), any()))
                .thenAnswer(call -> new AccountLookupResponseDTO("req-3", "payee",
                        List.of(new PaymentModalityDTO("00", "acc-payee", "bank-a")), call.getArgument(4)));

        service(false).accountLookup(CALLBACK, "payee", "00", "req-3", INSTITUTION);

        verify(applicationContext, never()).getBean(anyString());
        assertThat(callback().get("isValidated").asBoolean()).isTrue();
    }

    @Test
    void aValidatorThatCannotBeFoundMeansNotValidated() {
        registered("payee", "m1");
        when(applicationContext.getBean("validator"))
                .thenThrow(new org.springframework.beans.factory.NoSuchBeanDefinitionException("validator"));

        assertThat(service(true).accountlookupHelper(CALLBACK, "payee", "00", new IdentityDetails("m1", INSTITUTION, CREATED, "payee")))
                .isFalse();
    }

    @Test
    void oneFailingBeneficiaryDoesNotLoseTheBatchCallback() throws Exception {
        registered("good", "m-good");
        when(masterRepository.findByPayeeIdentityAndRegisteringInstitutionId("bad", INSTITUTION))
                .thenThrow(new IllegalStateException("two rows"));
        when(masterRepository.findByPayeeIdentityAndRegisteringInstitutionId("unknown", INSTITUTION)).thenReturn(Optional.empty());

        service(false).batchAccountLookup(CALLBACK, "batch-1", List.of(new BeneficiaryDTO("bad", null, null, null),
                new BeneficiaryDTO("good", null, null, null), new BeneficiaryDTO("unknown", null, null, null)), INSTITUTION);

        JsonNode callback = callback();
        assertThat(callback.get("requestID").asText()).isEqualTo("batch-1");
        assertThat(callback.get("beneficiaryDTOList")).singleElement()
                .satisfies(found -> assertThat(found.get("payeeIdentity").asText()).isEqualTo("good"));
    }
}
