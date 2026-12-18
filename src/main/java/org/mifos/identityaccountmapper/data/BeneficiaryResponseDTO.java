package org.mifos.identityaccountmapper.data;

import java.util.List;
import lombok.Getter;

/**
 * The answer to a register or update request (PHEE-473): the usual response fields, plus the failed cases that the
 * callback carries. A caller without a callback URL learns which beneficiaries were rejected from this body.
 */
@Getter
public class BeneficiaryResponseDTO extends ResponseDTO {

    private final int numberFailedCases;
    private final List<FailedCaseDTO> failedCases;

    public BeneficiaryResponseDTO(String responseCode, String responseDescription, String requestID, CallbackRequestDTO result) {
        super(responseCode, responseDescription, requestID);
        this.numberFailedCases = result == null ? 0 : result.getNumberFailedCases();
        this.failedCases = result == null || result.getFailedCases() == null ? List.of() : List.copyOf(result.getFailedCases());
    }
}
