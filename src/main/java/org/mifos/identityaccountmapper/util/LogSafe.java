package org.mifos.identityaccountmapper.util;

import java.nio.charset.StandardCharsets;
import org.springframework.web.util.UriUtils;

/**
 * Values that are safe to log. Payee identities, financial addresses and callback bodies are personal data: logs go to
 * Kibana and to anyone who can read the pod, so they carry request IDs and masked identifiers instead.
 */
public final class LogSafe {

    private static final int VISIBLE = 4;

    private LogSafe() {}

    /**
     * An identifier with all but its last four characters masked: {@code "0495822412"} becomes {@code "******2412"}.
     * Enough to tell two payees apart in a log, not enough to use.
     */
    public static String mask(String identifier) {
        if (identifier == null) {
            return "null";
        }
        if (identifier.length() <= VISIBLE) {
            return "*".repeat(identifier.length());
        }
        return "*".repeat(identifier.length() - VISIBLE) + identifier.substring(identifier.length() - VISIBLE);
    }

    /**
     * An exception as a log line, with the identifier masked wherever it appears in the message, as typed or
     * URL-encoded: {@code "IllegalStateException: AMS account-status call failed: ResourceAccessException caused by
     * ConnectException: Connection refused"}. Logging only the class name hid why a lookup failed.
     */
    public static String describe(Throwable e, String identifier) {
        String type = e.getClass().getSimpleName();
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return type;
        }
        if (identifier != null && !identifier.isEmpty()) {
            message = message.replace(identifier, mask(identifier)).replace(UriUtils.encodePathSegment(identifier, StandardCharsets.UTF_8),
                    mask(identifier));
        }
        return type + ": " + message;
    }
}
