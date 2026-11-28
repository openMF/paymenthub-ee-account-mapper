package org.mifos.identityaccountmapper.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mifos.identityaccountmapper.api.implementation.AccountLookupCallbackController;
import org.mifos.identityaccountmapper.exception.PayeeIdentityException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** PHEE-514 (4): payee identities and financial addresses went into the logs. */
@ExtendWith(OutputCaptureExtension.class)
class NoPersonalDataInLogsTest {

    private static final String IDENTITY = "0495822412";
    private static final String ACCOUNT = "000000017";

    @Test
    void anUnparseableCallbackIsLoggedWithoutItsContent(CapturedOutput output) throws Exception {
        AccountLookupCallbackController controller = new AccountLookupCallbackController();
        ReflectionTestUtils.setField(controller, "objectMapper", new ObjectMapper());

        controller.accountLookupCallback("{\"requestId\":\"r1\",\"isValidated\":\"" + IDENTITY + "\",\"x\":\"" + ACCOUNT + "\"}");
        controller.batchAccountLookupCallback("{\"requestID\":" + IDENTITY + ", \"" + ACCOUNT);

        assertThat(output).contains("Unparseable").doesNotContain(IDENTITY).doesNotContain(ACCOUNT);
    }

    @Test
    void aCallbackWithoutARequestIdIsLoggedWithoutItsContent(CapturedOutput output) throws Exception {
        AccountLookupCallbackController controller = new AccountLookupCallbackController();
        ReflectionTestUtils.setField(controller, "objectMapper", new ObjectMapper());

        controller.accountLookupCallback("{\"payeeIdentity\":\"" + IDENTITY + "\"}");

        assertThat(output).contains("without requestId").doesNotContain(IDENTITY);
    }

    @Test
    void theUnknownPayeeErrorMasksTheIdentity() {
        // thrown in the @Async lookup, so Spring's uncaught-exception handler logs this message at ERROR
        assertThat(PayeeIdentityException.payeeIdentityNotFound(IDENTITY)).hasMessageNotContaining(IDENTITY).hasMessageContaining("2412");
    }
}
