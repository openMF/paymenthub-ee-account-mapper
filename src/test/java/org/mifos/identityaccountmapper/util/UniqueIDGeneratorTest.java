package org.mifos.identityaccountmapper.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * PHEE-506: the callback ID was the first 12 digits of currentTimeMillis(), the same for every callback
 * in 10 ms, and the master ID's random part wasn't padded, so substring(0, 20) failed about one time in ten.
 */
class UniqueIDGeneratorTest {

    @Test
    void numbersAreUniqueDigitsOfTheRequestedLength() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String number = UniqueIDGenerator.generateUniqueNumber(20);
            assertThat(number).hasSize(20).containsOnlyDigits();
            seen.add(number);
        }
        assertThat(seen).hasSize(1000);
    }

    @Test
    void twelveDigitCallbackIdsDoNotCollideWithinAMillisecond() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            seen.add(UniqueIDGenerator.generateUniqueNumber(12));
        }
        assertThat(seen).hasSize(1000).allSatisfy(id -> assertThat(id).hasSize(12));
    }

    @Test
    void idsAreUniqueHexOfTheRequestedLength() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String id = UniqueIDGenerator.generateUniqueID(20);
            assertThat(id).hasSize(20).matches("[0-9a-f]{20}");
            seen.add(id);
        }
        assertThat(seen).hasSize(1000);
    }
}
