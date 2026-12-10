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
import org.mifos.identityaccountmapper.data.BeneficiaryDTO;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mifos.pheeidaccountvalidatorimpl.service.AccountValidationService;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-505: every lookup calls back, with the requestId, also when it fails. #148: one account_validation_enabled
 * setting governs the single lookup and the batch lookup.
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

    /** #148: one setting for both lookups. With validation on, the single lookup asks the validator. */
    @Test
    void withValidationOnTheSingleLookupAsksTheValidator() {
        registered("payee", "m1");
        AccountValidationService validator = mock(AccountValidationService.class);
        when(applicationContext.getBean("validator")).thenReturn(validator);
        when(validator.validateAccount(any(), any(), any(), any(), any())).thenReturn(false);

        assertThat(service(true).accountlookupHelper(CALLBACK, "payee", "00", new IdentityDetails("m1", INSTITUTION, CREATED, "payee")))
                .isFalse();
        verify(validator).validateAccount(any(), any(), any(), any(), any());
    }

    /** #148: with validation off, a registered payee is found without the check, as in the batch lookup. */
    @Test
    void withValidationOffTheSingleLookupFindsARegisteredPayeeWithoutTheValidator() {
        registered("payee", "m1");

        assertThat(service(false).accountlookupHelper(CALLBACK, "payee", "00", new IdentityDetails("m1", INSTITUTION, CREATED, "payee")))
                .isTrue();
        verify(applicationContext, never()).getBean(anyString());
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

    /**
     * PHEE-505 review: once the AMS can't be reached, the rest of the batch isn't checked (a hung AMS cost every payee
     * the full timeout); a payee the AMS rejects doesn't stop the checks.
     */
    @Test
    void afterTheAmsCannotBeReachedTheRestOfTheBatchIsNotChecked() throws Exception {
        registered("inactive", "m-1");
        registered("valid", "m-2");
        registered("first-down", "m-3");
        registered("skipped", "m-4");
        AccountValidationService validator = mock(AccountValidationService.class);
        when(applicationContext.getBean("validator")).thenReturn(validator);
        when(validator.validateAccount(eq("acc-inactive"), any(), any(), any(), any())).thenReturn(false);
        when(validator.validateAccount(eq("acc-valid"), any(), any(), any(), any())).thenReturn(true);
        when(validator.validateAccount(eq("acc-first-down"), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("AMS account-status call failed"));

        service(true)
                .batchAccountLookup(CALLBACK, "batch-2",
                        List.of(new BeneficiaryDTO("inactive", null, null, null), new BeneficiaryDTO("valid", null, null, null),
                                new BeneficiaryDTO("first-down", null, null, null), new BeneficiaryDTO("skipped", null, null, null)),
                        INSTITUTION);

        assertThat(callback().get("beneficiaryDTOList")).singleElement()
                .satisfies(found -> assertThat(found.get("payeeIdentity").asText()).isEqualTo("valid"));
        verify(validator, never()).validateAccount(eq("acc-skipped"), any(), any(), any(), any());
    }

    /** PHEE-505: modalities 03 and 04 reached the validator as null. */
    @Test
    void everyModalityCodeReachesTheValidatorAsItsName() {
        assertThat(AccountLookupService.toCode("03")).isEqualTo("03");
        assertThat(AccountLookupService.toCode("04")).isEqualTo("04");
        assertThat(AccountLookupService.toCode("MSISDN")).isEqualTo("01");
        registered("payee", "m1");
        AccountValidationService validator = mock(AccountValidationService.class);
        when(applicationContext.getBean("validator")).thenReturn(validator);
        when(validator.validateAccount(any(), any(), any(), any(), any())).thenReturn(true);

        service(true).accountlookupHelper(CALLBACK, "payee", "03", new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));

        verify(validator).validateAccount(any(), any(), eq("WALLET_ID"), any(), any());
    }

    @Test
    void anUnknownModalityIsNotValidatedAndTheValidatorIsNotAsked() {
        registered("payee", "m1");

        assertThat(service(true).accountlookupHelper(CALLBACK, "payee", "IBAN", new IdentityDetails("m1", INSTITUTION, CREATED, "payee")))
                .isFalse();
        verify(applicationContext, never()).getBean(anyString());
    }
}
