package org.mifos.identityaccountmapper.data;

/** The error codes a lookup callback can carry in {@code errorCode} (PHEE-505). */
public final class LookupErrors {

    /**
     * The account check couldn't get an answer from the AMS (it was down, timed out, or no validator is configured), so
     * nothing is known about the payees' accounts. Not the same as a rejected payee: the caller can try again.
     */
    public static final String ACCOUNT_VALIDATION_UNAVAILABLE = "ACCOUNT_VALIDATION_UNAVAILABLE";

    private LookupErrors() {}
}
