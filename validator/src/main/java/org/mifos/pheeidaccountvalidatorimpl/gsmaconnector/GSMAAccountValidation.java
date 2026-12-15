package org.mifos.pheeidaccountvalidatorimpl.gsmaconnector;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.mifos.pheeidaccountvalidatorimpl.service.AccountValidationService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriUtils;

@Slf4j
@Service(value = "gsma")
public class GSMAAccountValidation extends AccountValidationService {

    @Value("${gsma-connector.contactpoint}")
    public String gsmaConnectorContactPoint;
    @Value("${gsma-connector.endpoint.account-status}")
    public String accountStatusEndpoint;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    /**
     * The client is the validator's own, {@code validatorRestClient} (account-mapper's {@code HttpClientConfig}): 2 s
     * to connect and 10 s to answer by default. It shared the callbacks' 30 s and 30 s, so a hung AMS held a lookup for
     * up to a minute (PHEE-505).
     */
    public GSMAAccountValidation(@Qualifier("validatorRestClient") RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    /** Keeps the old behaviour: the status code is read below, so a 4xx or 5xx must not throw here. */
    private static void keepTheResponse(HttpRequest request, ClientHttpResponse response) {
        // deliberately nothing
    }

    @Override
    public Boolean validateAccount(String financialAddress, String tenant, String paymentModality, String payeeIdentity,
            String callbackURL) {
        // Fill a local copy: writing the result back into the singleton's template removed the placeholders after the
        // first call, so every later lookup queried the first identity's account.
        // encoded, so an identity with a space or slash can't break the URI or change the path
        // The account checked is the one the payee is registered with (#148): its financial address, of the type the
        // modality names (ACCOUNT_ID: the account number). This asked for the payee identity under that type, so for an
        // ACCOUNT_ID payee whose identity is a phone number the AMS found no account, and every check failed. The
        // Mojaloop validator already looks up the financial address. The identity is used only when no address is
        // registered.
        String identifier = financialAddress != null && !financialAddress.isBlank() ? financialAddress : payeeIdentity;
        String endpoint = accountStatusEndpoint.replace("identifierType", UriUtils.encodePathSegment(paymentModality, StandardCharsets.UTF_8))
                .replace("identifierId", UriUtils.encodePathSegment(identifier, StandardCharsets.UTF_8));

        ResponseEntity<String> response;
        try {
            response = restClient.get().uri(URI.create(gsmaConnectorContactPoint + endpoint)).header("Platform-TenantId", tenant).retrieve()
                    .onStatus(status -> true, GSMAAccountValidation::keepTheResponse).toEntity(String.class);
        } catch (RestClientException | IllegalArgumentException e) {
            // RestClient's own message holds the URL, which has the payee identity in its path, so neither it nor the
            // exception (as the cause) is kept. The root cause is what an operator needs to tell a refused connection,
            // an unknown host and a failed TLS handshake apart, so its type and message go in, scrubbed.
            throw new IllegalStateException("AMS account-status call failed: " + describeFailure(e, endpoint, identifier, payeeIdentity));
        }

        int status = response.getStatusCode().value();
        if (status >= 500 || status == 408 || status == 429) {
            // the AMS (or its connector) couldn't answer: the account is unknown, not rejected. Read as "not valid", a
            // Fineract outage reported every payee in a batch as not found (PHEE-505). Thrown, so the lookup treats
            // the AMS as unavailable.
            throw new IllegalStateException("AMS account-status call answered " + status);
        }
        if (status != 200) {
            // 404: no such account; 400: an unknown tenant or identifier
            return false;
        }
        Map<String, Object> responseMap;
        try {
            responseMap = objectMapper.readValue(response.getBody(), Map.class);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
        // The unused `responseMap.get("fieldName").toString()` that stood here threw a NullPointerException on every
        // call (the AMS account-status response has no such field), so this check was never reached.
        return "savingsAccountStatusType.active".equals(responseMap.get("accountStatus"));
    }

    private static final int MAX_DETAIL = 300;

    /**
     * The failure without the payee identity: {@code "ResourceAccessException caused by SSLHandshakeException: PKIX path
     * building failed: ..."}. The outer exception's message is left out (RestClient puts the request URL in it); the root
     * cause's message is kept with the request path and the identity replaced, in case they appear in it.
     */
    static String describeFailure(Throwable e, String requestPath, String... identities) {
        Throwable root = e;
        for (int depth = 0; root.getCause() != null && root.getCause() != root && depth < 10; depth++) {
            root = root.getCause();
        }
        String outer = e.getClass().getSimpleName();
        if (root == e) {
            return outer;
        }
        String detail = outer + " caused by " + root.getClass().getSimpleName();
        String message = root.getMessage();
        if (message == null || message.isBlank()) {
            return detail;
        }
        message = message.replace(requestPath, "<account-status path>");
        for (String identity : identities) {
            if (identity != null && !identity.isEmpty()) {
                message = message.replace(identity, "<payee identity>")
                        .replace(UriUtils.encodePathSegment(identity, StandardCharsets.UTF_8), "<payee identity>");
            }
        }
        if (message.length() > MAX_DETAIL) {
            message = message.substring(0, MAX_DETAIL) + "...";
        }
        return detail + ": " + message;
    }
}
