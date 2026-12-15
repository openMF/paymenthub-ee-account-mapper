package org.mifos.pheeidaccountvalidatorimpl.gsmaconnector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * A stub AMS account-status endpoint, answering every request with the given body and recording the paths it was
 * asked for.
 */
class GSMAAccountValidationTest {

    private HttpServer server;
    private final List<String> requestedPaths = new CopyOnWriteArrayList<>();
    private volatile String responseBody = "{\"accountStatus\":\"savingsAccountStatusType.active\"}";
    private GSMAAccountValidation validation;

    @BeforeEach
    void startStubAms() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPaths.add(exchange.getRequestURI().getRawPath());
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        validation = new GSMAAccountValidation(RestClient.create(), new ObjectMapper());
        validation.gsmaConnectorContactPoint = "http://127.0.0.1:" + server.getAddress().getPort();
        validation.accountStatusEndpoint = "/ams/accounts/identifierType/identifierId/status";
    }

    @AfterEach
    void stopStubAms() {
        server.stop(0);
    }

    /** PHEE-431: the template was overwritten on the first call, so call 2 for bob asked for alice's account. */
    @Test
    void eachLookupQueriesItsOwnAccount() {
        validateIgnoringOutcome("alice");
        validateIgnoringOutcome("bob");

        assertThat(requestedPaths).containsExactly("/ams/accounts/MSISDN/alice/status", "/ams/accounts/MSISDN/bob/status");
    }

    /**
     * #148: the payee's registered financial address is checked, not the payee identity. An ACCOUNT_ID payee registered
     * by phone number got "No account for ACCOUNT_ID 0495822412", so every check failed on Gazelle.
     */
    @Test
    void theRegisteredFinancialAddressIsCheckedNotThePayeeIdentity() {
        assertThat(validation.validateAccount("000000001", "bluebank", "ACCOUNT_ID", "0495822412", "http://callback")).isTrue();

        assertThat(requestedPaths).containsExactly("/ams/accounts/ACCOUNT_ID/000000001/status");
    }

    @Test
    void withNoFinancialAddressThePayeeIdentityIsChecked() {
        validation.validateAccount(" ", "bluebank", "MSISDN", "0495822412", "http://callback");

        assertThat(requestedPaths).containsExactly("/ams/accounts/MSISDN/0495822412/status");
    }

    /** PHEE-431: an unused responseMap.get("fieldName").toString() threw on every call before the status was read. */
    @Test
    void activeAccountIsValidAndAnyOtherStatusIsNot() {
        assertThat(validation.validateAccount("acc-1", "greenbank", "MSISDN", "alice", "http://callback")).isTrue();

        responseBody = "{\"accountStatus\":\"savingsAccountStatusType.closed\"}";
        assertThat(validation.validateAccount("acc-1", "greenbank", "MSISDN", "alice", "http://callback")).isFalse();
    }

    /** PHEE-514: RestClient's error message holds the URL, whose path is the payee identity. */
    @Test
    void aFailedCallDoesNotPutTheIdentityInTheException() {
        server.stop(0); // connection refused

        assertThatThrownBy(() -> validation.validateAccount("000000001", "greenbank", "ACCOUNT_ID", "0495822412", "http://callback"))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("0495822412").hasMessageNotContaining("000000001")
                .hasNoCause()
                // PHEE-514 review: the class name alone ("IllegalStateException") couldn't tell a refused connection
                // from a TLS failure, so the root cause stays in the message
                .hasMessageContaining("ConnectException");
    }

    @Test
    void theRootCauseIsKeptWithTheIdentityScrubbedOut() {
        String path = "/ams/accounts/MSISDN/0495%20822412/status";
        Exception failure = new org.springframework.web.client.ResourceAccessException(
                "I/O error on GET request for \"http://ams" + path + "\": handshake failed",
                new java.io.IOException("handshake failed for " + path + " (payee 0495 822412)",
                        new javax.net.ssl.SSLHandshakeException("PKIX path building failed for 0495%20822412")));

        String detail = GSMAAccountValidation.describeFailure(failure, path, "0495 822412");

        assertThat(detail).startsWith("ResourceAccessException caused by SSLHandshakeException: PKIX path building failed")
                .doesNotContain("0495").doesNotContain("822412").doesNotContain("http://ams");
    }

    @Test
    void aFailureWithNoCauseIsJustItsType() {
        assertThat(GSMAAccountValidation.describeFailure(new IllegalArgumentException("Illegal character in path: 0495822412"),
                "/x", "0495822412")).isEqualTo("IllegalArgumentException");
    }

    @Test
    void theAccountIsEncodedIntoThePath() {
        validateIgnoringOutcome("0495 822/412");

        // one path segment: the slash can't add a level to the path
        assertThat(requestedPaths).containsExactly("/ams/accounts/MSISDN/0495%20822%2F412/status");
    }

    /** The account queried is the financial address; here it doubles as the identity. */
    private void validateIgnoringOutcome(String financialAddress) {
        try {
            validation.validateAccount(financialAddress, "greenbank", "MSISDN", "payee-" + financialAddress, "http://callback");
        } catch (RuntimeException e) {
            // the outcome is covered separately; this test is about which account was queried
        }
    }
}
