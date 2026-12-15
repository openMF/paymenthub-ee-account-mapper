package org.mifos.identityaccountmapper.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** PHEE-514 (4): payee identities were logged in full. */
class LogSafeTest {

    @Test
    void keepsOnlyTheLastFourCharacters() {
        assertThat(LogSafe.mask("0495822412")).isEqualTo("******2412");
        assertThat(LogSafe.mask("12345")).isEqualTo("*2345");
    }

    @Test
    void masksShortValuesCompletelyAndSurvivesNull() {
        assertThat(LogSafe.mask("1234")).isEqualTo("****");
        assertThat(LogSafe.mask("")).isEmpty();
        assertThat(LogSafe.mask(null)).isEqualTo("null");
    }

    /** PHEE-514 review: account-validation failures were logged as the exception class name only. */
    @Test
    void describeKeepsTheMessageAndMasksTheIdentity() {
        Exception e = new IllegalStateException("no account for 0495822412 at /accounts/MSISDN/0495822412");

        assertThat(LogSafe.describe(e, "0495822412"))
                .isEqualTo("IllegalStateException: no account for ******2412 at /accounts/MSISDN/******2412");
    }

    @Test
    void describeMasksTheUrlEncodedIdentityToo() {
        assertThat(LogSafe.describe(new RuntimeException("GET /accounts/0495%20822412/status failed"), "0495 822412"))
                .isEqualTo("RuntimeException: GET /accounts/*******2412/status failed");
    }

    @Test
    void describeWithoutAMessageIsTheType() {
        assertThat(LogSafe.describe(new NullPointerException(), "0495822412")).isEqualTo("NullPointerException");
        assertThat(LogSafe.describe(new IllegalStateException("x"), null)).isEqualTo("IllegalStateException: x");
    }
}
