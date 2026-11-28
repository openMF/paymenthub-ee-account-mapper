package org.mifos.identityaccountmapper.util;

import java.security.SecureRandom;

/**
 * Random identifiers. Both used java.util.Random with the current time: generateUniqueNumber took the first digits of
 * currentTimeMillis(), so every callback in the same 10 ms got the same 12-digit requestID, and its random part wasn't
 * padded, so a 20-digit master ID failed about 1 time in 10 (PHEE-506).
 */
public final class UniqueIDGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UniqueIDGenerator() {}

    /** {@code length} random decimal digits. */
    public static String generateUniqueNumber(int length) {
        StringBuilder digits = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            digits.append(RANDOM.nextInt(10));
        }
        return digits.toString();
    }

    /** {@code length} random lower-case hex characters. */
    public static String generateUniqueID(int length) {
        StringBuilder hex = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            hex.append(Character.forDigit(RANDOM.nextInt(16), 16));
        }
        return hex.toString();
    }
}
