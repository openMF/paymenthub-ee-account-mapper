package org.mifos.identityaccountmapper.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.api.implementation.RegisterBeneficiaryApiController;
import org.mifos.identityaccountmapper.api.implementation.UpdateBeneficiaryApiController;
import org.mifos.identityaccountmapper.api.implementation.UpdatePaymentModalityApiController;
import org.mifos.identityaccountmapper.config.CallbackHeaderFilter;
import org.mifos.identityaccountmapper.interceptor.ValidatorInterceptor;
import org.mifos.identityaccountmapper.service.AddUpdatePaymentModalityService;
import org.mifos.identityaccountmapper.service.RegisterBeneficiaryService;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * PHEE-483 through MockMvc: the register and update controllers receive the callback URL whichever header carries it,
 * and an endpoint that needs a callback still refuses a request with neither header. The services are mocks; only what
 * the controllers pass them is checked.
 */
class CallbackHeaderControllersTest {

    private static final String INSTITUTION = "X-Registering-Institution-ID";
    private static final String BODY = "{\"requestID\":\"111111111111\",\"beneficiaries\":[]}";

    private final RegisterBeneficiaryService registerService = mock(RegisterBeneficiaryService.class);
    private final AddUpdatePaymentModalityService modalityService = mock(AddUpdatePaymentModalityService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        RegisterBeneficiaryApiController register = new RegisterBeneficiaryApiController();
        ReflectionTestUtils.setField(register, "registerBeneficiaryService", registerService);
        UpdateBeneficiaryApiController update = new UpdateBeneficiaryApiController();
        ReflectionTestUtils.setField(update, "addUpdatePaymentModalityService", modalityService);
        UpdatePaymentModalityApiController modality = new UpdatePaymentModalityApiController();
        ReflectionTestUtils.setField(modality, "addUpdatePaymentModalityService", modalityService);
        mvc = MockMvcBuilders.standaloneSetup(register, update, modality).addFilters(new CallbackHeaderFilter())
                .addInterceptors(new ValidatorInterceptor(new ObjectMapper())).build();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request) {
        return request.header(INSTITUTION, "tenant-a").contentType(MediaType.APPLICATION_JSON).content(BODY);
    }

    @Test
    void registerTakesTheSpecHeader() throws Exception {
        mvc.perform(json(post("/beneficiary")).header(CallbackHeaderFilter.SPEC_HEADER, "http://spec-cb"));
        verify(registerService).registerBeneficiary(eq("http://spec-cb"), any(), eq("tenant-a"));
    }

    @Test
    void registerStillTakesTheOldHeader() throws Exception {
        mvc.perform(json(post("/beneficiary")).header(CallbackHeaderFilter.LEGACY_HEADER, "http://old-cb"));
        verify(registerService).registerBeneficiary(eq("http://old-cb"), any(), eq("tenant-a"));
    }

    @Test
    void updateTakesTheSpecHeader() throws Exception {
        mvc.perform(json(put("/beneficiary")).header(CallbackHeaderFilter.SPEC_HEADER, "http://spec-cb"));
        verify(modalityService).updatePaymentModality(eq("http://spec-cb"), any(), eq("tenant-a"));
    }

    @Test
    void updateStillTakesTheOldHeader() throws Exception {
        mvc.perform(json(put("/beneficiary")).header(CallbackHeaderFilter.LEGACY_HEADER, "http://old-cb"));
        verify(modalityService).updatePaymentModality(eq("http://old-cb"), any(), eq("tenant-a"));
    }

    @Test
    void theOldHeaderWinsWhenBothAreSent() throws Exception {
        mvc.perform(json(post("/beneficiary")).header(CallbackHeaderFilter.LEGACY_HEADER, "http://old-cb")
                .header(CallbackHeaderFilter.SPEC_HEADER, "http://spec-cb"));
        verify(registerService).registerBeneficiary(eq("http://old-cb"), any(), eq("tenant-a"));
    }

    @Test
    void theSpecHeaderSatisfiesAnEndpointThatNeedsACallback() throws Exception {
        mvc.perform(json(put("/paymentModality")).header(CallbackHeaderFilter.SPEC_HEADER, "http://spec-cb"));
        verify(modalityService).updatePaymentModality(eq("http://spec-cb"), any(), eq("tenant-a"));
    }

    @Test
    void anEndpointThatNeedsACallbackRefusesARequestWithNeitherHeader() throws Exception {
        mvc.perform(json(put("/paymentModality"))).andExpect(status().isBadRequest());
        verify(modalityService, never()).updatePaymentModality(anyString(), any(), anyString());
    }
}
