package org.mifos.identityaccountmapper.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * RestAssured followed redirects on a GET, and the client that replaces it has to as well. This starts a small server
 * that answers 302 once, so the account-status lookup, which is a GET, keeps working when its target moves.
 */
class HttpClientConfigTest {

    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/here");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/here", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/hang", exchange -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void followsARedirectTheWayRestAssuredDid() throws Exception {
        RestClient restClient = new HttpClientConfig()
                .restClient(properties(true, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5)));

        ResponseEntity<String> response = restClient.get().uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/moved"))
                .retrieve().toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("ok");
    }

    /** PHEE-506: no read timeout, so five callback targets that never answered held the whole async pool. */
    @Test
    void givesUpOnATargetThatNeverAnswers() throws Exception {
        RestClient restClient = new HttpClientConfig()
                .restClient(properties(false, Duration.ofSeconds(5), Duration.ofMillis(300), Duration.ofSeconds(5)));
        long started = System.nanoTime();

        assertThatThrownBy(() -> restClient.put().uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/hang")).body("{}")
                .retrieve().toBodilessEntity()).isInstanceOf(ResourceAccessException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * PHEE-505: the validator's AMS calls have their own, shorter read timeout. They shared the callbacks' 30 s, so a
     * hung AMS held a lookup for up to a minute.
     */
    @Test
    void theValidatorClientGivesUpOnItsOwnTimeout() throws Exception {
        HttpClientProperties properties = properties(false, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMillis(300));
        RestClient validatorClient = new HttpClientConfig().validatorRestClient(properties);
        long started = System.nanoTime();

        assertThatThrownBy(() -> validatorClient.get().uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/hang"))
                .retrieve().toBodilessEntity()).isInstanceOf(ResourceAccessException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    /** Callback connect and read timeouts as given, the validator's connect timeout 2 s, its read timeout as given. */
    private static HttpClientProperties properties(boolean trustAll, Duration connect, Duration read, Duration validatorRead) {
        return new HttpClientProperties(trustAll, connect, read, Duration.ofSeconds(2), validatorRead);
    }
}
