package org.mifos.identityaccountmapper.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the shared outgoing HTTP client.
 *
 * <p>
 * {@code trust-all} turns certificate and hostname checking off for HTTPS calls. It defaults to false: with it on, the
 * callbacks (which carry payee identities and financial addresses) and the GSMA validator's AMS answers can be read or
 * forged by anyone on the path. A deployment that calls HTTPS targets with self-signed certificates can set it
 * deliberately; the service then logs a WARN at startup.
 * </p>
 */
@ConfigurationProperties(prefix = "http.client")
public record HttpClientProperties(@DefaultValue("false") boolean trustAll, @DefaultValue("30s") Duration connectTimeout) {
}
