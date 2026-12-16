package org.mifos.identityaccountmapper.data;

import org.mifos.connector.common.channel.dto.PhErrorDTO;

/**
 * What a register or update request came to: a validation error, or the result its callback carries (PHEE-473).
 *
 * @param error
 *            why the request was refused as a whole; null if it was processed
 * @param result
 *            the beneficiaries that failed, and why; null if the request was refused
 */
public record BeneficiaryOutcome(PhErrorDTO error, CallbackRequestDTO result) {

    public static BeneficiaryOutcome refused(PhErrorDTO error) {
        return new BeneficiaryOutcome(error, null);
    }

    public static BeneficiaryOutcome processed(CallbackRequestDTO result) {
        return new BeneficiaryOutcome(null, result);
    }
}
