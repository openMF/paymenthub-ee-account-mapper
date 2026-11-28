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
}
