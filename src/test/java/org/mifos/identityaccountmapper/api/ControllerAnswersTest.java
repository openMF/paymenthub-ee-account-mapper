package org.mifos.identityaccountmapper.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mifos.connector.common.channel.dto.PhErrorDTO;
import org.mifos.identityaccountmapper.api.implementation.AccountLookupApiController;
import org.mifos.identityaccountmapper.api.implementation.BatchAccountLookupApiController;
import org.mifos.identityaccountmapper.api.implementation.FetchBeneficiariesApiController;
import org.mifos.identityaccountmapper.api.implementation.RegisterBeneficiaryApiController;
import org.mifos.identityaccountmapper.api.implementation.UpdatePaymentModalityApiController;
import org.mifos.identityaccountmapper.data.BeneficiaryOutcome;
import org.mifos.identityaccountmapper.data.CallbackRequestDTO;
import org.mifos.identityaccountmapper.data.FailedCaseDTO;
import org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException;
import org.mifos.identityaccountmapper.interceptor.ValidatorInterceptor;
import org.mifos.identityaccountmapper.service.AccountLookupService;
import org.mifos.identityaccountmapper.service.AddUpdatePaymentModalityService;
import org.mifos.identityaccountmapper.service.FetchBeneficiariesService;
import org.mifos.identityaccountmapper.service.RegisterBeneficiaryService;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * PHEE-505 / PHEE-506, through MockMvc and the header interceptor: what each endpoint answers, so a caller that
 * would otherwise wait for a callback learns of the failure.
 */
class ControllerAnswersTest {

    private static final String CALLBACK = "X-CallbackURL";
    private static final String INSTITUTION = "X-Registering-Institution-ID";
    private static final String BODY = "{\"requestID\":\"111111111111\",\"beneficiaries\":[]}";

    private final AccountLookupService accountLookupService = mock(AccountLookupService.class);
    private final AddUpdatePaymentModalityService modalityService = mock(AddUpdatePaymentModalityService.class);
    private final FetchBeneficiariesService fetchService = mock(FetchBeneficiariesService.class);
    private final RegisterBeneficiaryService registerService = mock(RegisterBeneficiaryService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AccountLookupApiController lookup = new AccountLookupApiController();
        ReflectionTestUtils.setField(lookup, "accountLookupService", accountLookupService);
        BatchAccountLookupApiController batch = new BatchAccountLookupApiController();
        ReflectionTestUtils.setField(batch, "accountLookupService", accountLookupService);
        UpdatePaymentModalityApiController update = new UpdatePaymentModalityApiController();
        ReflectionTestUtils.setField(update, "addUpdatePaymentModalityService", modalityService);
        FetchBeneficiariesApiController fetch = new FetchBeneficiariesApiController();
        ReflectionTestUtils.setField(fetch, "fetchBeneficiariesService", fetchService);
        RegisterBeneficiaryApiController register = new RegisterBeneficiaryApiController();
        ReflectionTestUtils.setField(register, "registerBeneficiaryService", registerService);
        mvc = MockMvcBuilders.standaloneSetup(lookup, batch, update, fetch, register)
                .addInterceptors(new ValidatorInterceptor(new ObjectMapper())).build();
    }

    @Test
    void aSingleLookupWithoutACallbackUrlIsABadRequest() throws Exception {
        mvc.perform(get("/beneficiary").param("payeeIdentity", "p").param("paymentModality", "00").param("requestId", "r")
                .header(INSTITUTION, "tenant-a")).andExpect(status().isBadRequest());
        verify(accountLookupService, never()).accountLookup(any(), any(), any(), any(), any());
    }

    @Test
    void aBatchLookupWithoutAnInstitutionIsStillAccepted() throws Exception {
        // bulk-processor takes the institution as optional; the callback then lists every payee as not found
        mvc.perform(post("/accountLookup").header(CALLBACK, "http://cb").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted());
        verify(accountLookupService).batchAccountLookup(eq("http://cb"), eq("111111111111"), any(), eq(null));
    }

    @Test
    void aModalityUpdateThatFailsValidationIsABadRequest() throws Exception {
        when(modalityService.updatePaymentModality(anyString(), any(), anyString())).thenReturn(BeneficiaryOutcome.refused(new PhErrorDTO()));

        mvc.perform(put("/paymentModality").header(CALLBACK, "http://cb").header(INSTITUTION, "tenant-a")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isBadRequest());
    }

    @Test
    void anUnknownPayeeIsNotFound() throws Exception {
        when(fetchService.fetchBeneficiary("nobody", "tenant-a")).thenReturn(Optional.empty());

        mvc.perform(get("/beneficiaries/nobody").header(INSTITUTION, "tenant-a")).andExpect(status().isNotFound());
    }

    @Test
    void anUndeliveredRegistrationCallbackIsABadGatewayWithTheFailures() throws Exception {
        CallbackRequestDTO callback = new CallbackRequestDTO("222222222222", "111111111111", 1,
                List.of(new FailedCaseDTO("payee", "00", "Beneficiary already registered")));
        when(registerService.registerBeneficiary(anyString(), any(), anyString())).thenThrow(new CallbackNotDeliveredException(callback));

        mvc.perform(post("/beneficiary").header(CALLBACK, "http://cb").header(INSTITUTION, "tenant-a")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.failedCases[0].failureReason").value("Beneficiary already registered"));
    }

    @Test
    void aRegistrationWithoutACallbackUrlIsAnsweredWithItsFailedCases() throws Exception {
        // PHEE-473: the callback is optional, and the response body lists the rejected beneficiaries
        CallbackRequestDTO result = new CallbackRequestDTO("222222222222", "111111111111", 1,
                List.of(new FailedCaseDTO("payee", "00", "Beneficiary already registered")));
        when(registerService.registerBeneficiary(org.mockito.ArgumentMatchers.isNull(), any(), anyString()))
                .thenReturn(BeneficiaryOutcome.processed(result));

        mvc.perform(post("/beneficiary").header(INSTITUTION, "tenant-a").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.requestID").value("111111111111"))
                .andExpect(jsonPath("$.numberFailedCases").value(1))
                .andExpect(jsonPath("$.failedCases[0].failureReason").value("Beneficiary already registered"));
    }

    @Test
    void aModalityUpdateStillNeedsItsCallbackUrl() throws Exception {
        mvc.perform(put("/paymentModality").header(INSTITUTION, "tenant-a").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aBlankCallbackUrlCountsAsNone() throws Exception {
        mvc.perform(put("/paymentModality").header(CALLBACK, " ").header(INSTITUTION, "tenant-a").contentType(MediaType.APPLICATION_JSON)
                .content(BODY)).andExpect(status().isBadRequest());
    }
}
