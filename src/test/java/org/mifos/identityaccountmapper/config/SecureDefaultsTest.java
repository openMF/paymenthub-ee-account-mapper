package org.mifos.identityaccountmapper.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * PHEE-514 (2) and (3): trust-all was on by default, and application.yml shipped root / mysql as the database
 * credentials.
 */
class SecureDefaultsTest {

    @Configuration
    @EnableConfigurationProperties(HttpClientProperties.class)
    static class HttpClientOnly {}

    @Test
    void trustAllIsOffUnlessSetDeliberately() {
        new ApplicationContextRunner().withUserConfiguration(HttpClientOnly.class)
                .run(context -> assertThat(context.getBean(HttpClientProperties.class).trustAll()).isFalse());
        new ApplicationContextRunner().withUserConfiguration(HttpClientOnly.class).withPropertyValues("http.client.trust-all=true")
                .run(context -> assertThat(context.getBean(HttpClientProperties.class).trustAll()).isTrue());
    }

    /** PHEE-505: the validator's AMS calls default to 2 s and 10 s; the callbacks keep 30 s and 30 s. */
    @Test
    void theValidatorHasShorterTimeoutsThanTheCallbacks() {
        new ApplicationContextRunner().withUserConfiguration(HttpClientOnly.class).run(context -> {
            HttpClientProperties properties = context.getBean(HttpClientProperties.class);
            assertThat(properties.validatorConnectTimeout()).isEqualTo(java.time.Duration.ofSeconds(2));
            assertThat(properties.validatorReadTimeout()).isEqualTo(java.time.Duration.ofSeconds(10));
            assertThat(properties.connectTimeout()).isEqualTo(java.time.Duration.ofSeconds(30));
            assertThat(properties.readTimeout()).isEqualTo(java.time.Duration.ofSeconds(30));
        });
    }

    @Test
    void startupFailsWithoutDatabaseCredentialsAndNamesThem() {
        new ApplicationContextRunner().withUserConfiguration(DatasourceCredentialsCheck.class)
                .withPropertyValues("spring.datasource.username=mifos").run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasMessageContaining("spring.datasource.password (SPRING_DATASOURCE_PASSWORD)")
                            .hasMessageNotContaining("username").hasMessageNotContaining("USERNAME");
                });
    }

    @Test
    void startsWithCredentialsSet() {
        new ApplicationContextRunner().withUserConfiguration(DatasourceCredentialsCheck.class)
                .withPropertyValues("spring.datasource.username=mifos", "spring.datasource.password=secret")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void theShippedApplicationYamlHasNoCredentials() throws Exception {
        String yaml = new String(getClass().getResourceAsStream("/application.yml").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(yaml).doesNotContain("password: mysql").doesNotContain("username: root");
    }
}
