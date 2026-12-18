package org.mifos.identityaccountmapper.service;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.data.CallbackRequestDTO;
import org.springframework.web.client.RestClient;

/**
 * PHEE-473 made the callback optional for register and update. A caller that sends a callback URL still gets the
 * callback, once, with the body it was given.
 */
class CallbackStillSentTest {

    private static final String URL = "http://callback.example/notify";

    @Test
    void aCallerWithACallbackUrlStillGetsTheCallback() {
        SendCallbackService service = spy(new SendCallbackService(RestClient.builder().build()));
        doReturn(true).when(service).sendCallback(anyString(), anyString());
        CallbackRequestDTO callback = service.createRequestBody(List.of(), "111111111111");

        service.deliverIfRequested(callback, "{\"requestID\":\"111111111111\"}", URL);

        verify(service, times(1)).sendCallback("{\"requestID\":\"111111111111\"}", URL);
    }
}
