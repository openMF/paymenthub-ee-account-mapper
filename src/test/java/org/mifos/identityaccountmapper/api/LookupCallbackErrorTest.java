package org.mifos.identityaccountmapper.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import io.camunda.zeebe.client.api.command.PublishMessageCommandStep1.PublishMessageCommandStep3;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.api.implementation.AccountLookupCallbackController;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** PHEE-505: a single lookup that failed because the AMS couldn't be asked tells the workflow why. */
class LookupCallbackErrorTest {

    private final ZeebeClient zeebeClient = mock(ZeebeClient.class, RETURNS_DEEP_STUBS);

    @SuppressWarnings("unchecked")
    private Map<String, Object> published(String body) throws Exception {
        AccountLookupCallbackController controller = new AccountLookupCallbackController();
        ReflectionTestUtils.setField(controller, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(controller, "zeebeClient", zeebeClient);
        PublishMessageCommandStep3 step = zeebeClient.newPublishMessageCommand().messageName(anyString()).correlationKey(anyString())
                .timeToLive(any(Duration.class));

        assertThat(controller.accountLookupCallback(body).getStatusCode().value()).isEqualTo(200);

        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(step).variables(variables.capture());
        return variables.getValue();
    }

    @Test
    void anUnavailableLookupPublishesItsErrorCode() throws Exception {
        Map<String, Object> variables = published("{\"requestId\":\"r1\",\"payeeIdentity\":\"p\",\"paymentModalityList\":[],"
                + "\"isValidated\":false,\"errorCode\":\"ACCOUNT_VALIDATION_UNAVAILABLE\",\"errorDescription\":\"AMS down\"}");

        assertThat(variables).containsEntry("accountLookupFailed", true).containsEntry("errorCode", "ACCOUNT_VALIDATION_UNAVAILABLE")
                .containsEntry("errorDescription", "AMS down");
    }

    @Test
    void aRejectedPayeePublishesNoErrorCode() throws Exception {
        Map<String, Object> variables = published(
                "{\"requestId\":\"r2\",\"payeeIdentity\":\"p\",\"paymentModalityList\":[],\"isValidated\":false}");

        assertThat(variables).containsEntry("accountLookupFailed", true).doesNotContainKey("errorCode");
    }
}
