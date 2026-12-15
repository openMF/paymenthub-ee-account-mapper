package org.mifos.identityaccountmapper.data;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class BatchAccountLookupResponseDTO {

    private String requestID;
    private String registeringInstitutionId;
    private List<BeneficiaryDTO> beneficiaryDTOList;

    /**
     * Set only when the lookup itself failed, for example {@link LookupErrors#ACCOUNT_VALIDATION_UNAVAILABLE}: the AMS
     * couldn't be asked, so nothing is known about the payees. Left out of the JSON otherwise (PHEE-505).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String errorCode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String errorDescription;

    public BatchAccountLookupResponseDTO(String requestID, String registeringInstitutionId, List<BeneficiaryDTO> beneficiaryDTOList) {
        this(requestID, registeringInstitutionId, beneficiaryDTOList, null, null);
    }
}
