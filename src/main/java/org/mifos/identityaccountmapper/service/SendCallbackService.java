package org.mifos.identityaccountmapper.service;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.mifos.identityaccountmapper.data.CallbackRequestDTO;
import org.mifos.identityaccountmapper.data.FailedCaseDTO;
import org.mifos.identityaccountmapper.domain.ErrorTracking;
import org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException;
import org.mifos.identityaccountmapper.util.UniqueIDGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class SendCallbackService {

    private static final Logger logger = LoggerFactory.getLogger(SendCallbackService.class);

    private final RestClient restClient;

    public SendCallbackService(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * Sends a register or update request's callback, if the caller gave a callback URL. The URL is optional (PHEE-473):
     * the response body carries the same failed cases.
     *
     * @param body
     *            the callback as JSON; null if it couldn't be written
     * @throws CallbackNotDeliveredException
     *             if there is a callback URL and the callback couldn't be written or delivered
     */
    public void deliverIfRequested(CallbackRequestDTO callback, String body, String callbackURL) {
        if (callbackURL == null || callbackURL.isBlank()) {
            logger.debug("No callback URL for request {}; the response carries its result", callback.getRegisterRequestID());
            return;
        }
        if (body == null || !sendCallback(body, callbackURL)) {
            throw new CallbackNotDeliveredException(callback);
        }
    }

    /**
     * Sends the callback once. A non-2xx answer was logged at DEBUG only, and a failed connection or a malformed URL
     * threw out of an {@code @Async} method, where it was lost (PHEE-505): both are logged at WARN now, with the
     * target's host; the caller's work isn't undone.
     *
     * @return whether the target answered 2xx
     */
    public boolean sendCallback(String body, String callbackURL) {
        String host = hostOf(callbackURL);
        // the body carries payee identities and financial addresses: log its size, not its content
        logger.debug("Sending callback of {} characters to {}", body.length(), host);
        try {
            ResponseEntity<String> response = restClient.put().uri(URI.create(callbackURL)).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().onStatus(status -> true, SendCallbackService::keepTheResponse).toEntity(String.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                logger.warn("Callback to {} answered {}", host, response.getStatusCode().value());
                return false;
            }
            logger.debug("Callback to {} answered {}", host, response.getStatusCode().value());
            return true;
        } catch (RuntimeException e) {
            logger.warn("Callback to {} failed: {}", host, e.getClass().getSimpleName());
            return false;
        }
    }

    private static String hostOf(String callbackURL) {
        try {
            return URI.create(callbackURL).getHost();
        } catch (RuntimeException e) {
            return "(invalid URL)";
        }
    }

    /**
     * Keeps the old behaviour: RestAssured did not throw on a 4xx or 5xx either, it handed the response back and the
     * caller decided. Without this, RestClient would throw instead.
     */
    private static void keepTheResponse(HttpRequest request, ClientHttpResponse response) {
        // deliberately nothing
    }

    public CallbackRequestDTO createRequestBody(List<ErrorTracking> errorTrackingList, String requestId) {
        List<FailedCaseDTO> failedCaseList = new ArrayList<>();
        int numberFailedCases = 0;
        for (ErrorTracking error : errorTrackingList) {
            failedCaseList.add(new FailedCaseDTO(error.getPayeeIdentity(), error.getModality(), error.getErrorDescription()));
            numberFailedCases++;
        }

        return new CallbackRequestDTO(UniqueIDGenerator.generateUniqueNumber(12), requestId, numberFailedCases, failedCaseList);
    }
}
