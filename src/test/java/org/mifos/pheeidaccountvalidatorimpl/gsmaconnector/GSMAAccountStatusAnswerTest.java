package org.mifos.pheeidaccountvalidatorimpl.gsmaconnector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * PHEE-505: the AMS connector's answer decides valid, not valid, or unavailable. Any non-200 was "not valid", so a
 * Fineract outage (the connector answering 5xx) reported every payee in a batch as not found.
 */
class GSMAAccountStatusAnswerTest {

    private HttpServer server;
    private GSMAAccountValidation validator;

    @BeforeEach
    void startAms() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ams/accounts/ACCOUNT_ID/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String account = path.substring("/ams/accounts/ACCOUNT_ID/".length(), path.lastIndexOf("/status"));
            int status = switch (account) {
                case "active", "closed" -> 200;
                case "unknown" -> 404;
                default -> Integer.parseInt(account);
            };
            byte[] body = (status == 200 ? "{\"accountStatus\":\"savingsAccountStatusType." + account + "\"}" : "{}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        validator = new GSMAAccountValidation(RestClient.create(), new ObjectMapper());
        validator.gsmaConnectorContactPoint = "http://127.0.0.1:" + server.getAddress().getPort();
        validator.accountStatusEndpoint = "/ams/accounts/identifierType/identifierId/status";
    }

    @AfterEach
    void stopAms() {
        server.stop(0);
    }

    private Boolean check(String account) {
        return validator.validateAccount(account, "greenbank", "ACCOUNT_ID", "payee", null);
    }

    @Test
    void anActiveAccountIsValidAndAnyOtherAnswerFromTheAmsIsNot() {
        assertThat(check("active")).isTrue();
        assertThat(check("closed")).isFalse();
        assertThat(check("unknown")).isFalse();
        assertThat(check("400")).isFalse();
    }

    @Test
    void aServerErrorOrBusyAnswerMeansTheAmsIsUnavailable() {
        for (String status : new String[] { "500", "502", "503", "504", "408", "429" }) {
            assertThatThrownBy(() -> check(status)).as("answer %s", status).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(status);
        }
    }
}
