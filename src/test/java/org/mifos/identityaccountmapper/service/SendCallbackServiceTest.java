package org.mifos.identityaccountmapper.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The callback used to go out through RestAssured. These tests fix what the call looks like on the wire, so the swap to
 * RestClient can be checked without deploying anything: same method, same content type, same body, same URL, and a
 * failing callback still does not throw at the caller.
 */
class SendCallbackServiceTest {

    @Test
    void sendsThePayloadAsAJsonPutToTheCallbackUrl() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://callback.example/notify")).andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON)).andExpect(content().string("{\"requestID\":\"abc\"}"))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));

        new SendCallbackService(builder.build()).sendCallback("{\"requestID\":\"abc\"}", "http://callback.example/notify");

        server.verify();
    }

    @Test
    void doesNotThrowWhenTheCallbackTargetAnswersWithAnError() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://callback.example/notify")).andRespond(withServerError());

        SendCallbackService service = new SendCallbackService(builder.build());

        assertThatCode(() -> service.sendCallback("{}", "http://callback.example/notify")).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void reportsANon2xxAnswerAsNotDelivered() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://callback.example/notify")).andRespond(withServerError());

        assertThat(new SendCallbackService(builder.build()).sendCallback("{}", "http://callback.example/notify")).isFalse();
    }

    @Test
    void reportsA2xxAnswerAsDelivered() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://callback.example/notify")).andRespond(withSuccess());

        assertThat(new SendCallbackService(builder.build()).sendCallback("{}", "http://callback.example/notify")).isTrue();
    }

    /** PHEE-505: a failed connection or a malformed URL threw out of an @Async method and was lost. */
    @Test
    void doesNotThrowWhenTheTargetCannotBeReachedOrTheUrlIsMalformed() {
        SendCallbackService service = new SendCallbackService(RestClient.builder().build());

        assertThat(service.sendCallback("{}", "http://127.0.0.1:1/notify")).isFalse();
        assertThat(service.sendCallback("{}", "not a url")).isFalse();
    }

    @Test
    void withoutACallbackUrlNothingIsSent() {
        // PHEE-473: register and update can be answered in the response body instead
        SendCallbackService service = org.mockito.Mockito.spy(new SendCallbackService(RestClient.builder().build()));
        org.mifos.identityaccountmapper.data.CallbackRequestDTO callback = service.createRequestBody(java.util.List.of(), "111111111111");

        service.deliverIfRequested(callback, "{}", null);
        service.deliverIfRequested(callback, "{}", " ");

        org.mockito.Mockito.verify(service, org.mockito.Mockito.never()).sendCallback(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void aCallbackThatCantBeDeliveredOrWrittenIsAnError() {
        SendCallbackService service = org.mockito.Mockito.spy(new SendCallbackService(RestClient.builder().build()));
        org.mockito.Mockito.doReturn(false).when(service).sendCallback("{}", "http://callback.example/notify");
        org.mifos.identityaccountmapper.data.CallbackRequestDTO callback = service.createRequestBody(java.util.List.of(), "111111111111");

        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> service.deliverIfRequested(callback, "{}", "http://callback.example/notify"))
                .isInstanceOf(org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException.class);
        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> service.deliverIfRequested(callback, null, "http://callback.example/notify"))
                .isInstanceOf(org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException.class);
    }
}
