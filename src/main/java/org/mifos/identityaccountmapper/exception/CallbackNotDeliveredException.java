package org.mifos.identityaccountmapper.exception;

import org.mifos.identityaccountmapper.data.CallbackRequestDTO;

/**
 * A synchronous request (register, update) was processed, but its callback couldn't be delivered. The controller
 * answers 502 with the callback's body, so the caller still learns which beneficiaries failed (PHEE-505).
 * Before, an unreachable target answered 500 with nothing.
 */
public class CallbackNotDeliveredException extends RuntimeException {

    private final transient CallbackRequestDTO callback;

    public CallbackNotDeliveredException(CallbackRequestDTO callback) {
        super("The callback for request " + callback.getRegisterRequestID() + " could not be delivered");
        this.callback = callback;
    }

    public CallbackRequestDTO callback() {
        return callback;
    }
}
