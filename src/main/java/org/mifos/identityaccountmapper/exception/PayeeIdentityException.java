package org.mifos.identityaccountmapper.exception;

import java.text.MessageFormat;
import org.mifos.identityaccountmapper.util.LogSafe;

public class PayeeIdentityException extends RuntimeException {

    public PayeeIdentityException(String message) {
        super(message);
    }

    /**
     * The identity is masked: this message is logged (an uncaught exception in an {@code @Async} lookup is logged at
     * ERROR) and recorded as the beneficiary's error, and the caller already knows which payee it asked about.
     */
    public static PayeeIdentityException payeeIdentityNotFound(final String payeeIdentity) {
        String stringWithPlaceHolder = "Payee Identity with {0} does not exist!";
        return new PayeeIdentityException(MessageFormat.format(stringWithPlaceHolder, LogSafe.mask(payeeIdentity)));
    }
}
