package org.mifos.identityaccountmapper.service;

import java.util.List;
import java.util.Optional;
import org.mifos.identityaccountmapper.data.FetchBeneficiariesResponseDTO;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class FetchBeneficiariesService {

    private final MasterRepository masterRepository;
    private final PaymentModalityRepository paymentModalityRepository;

    @Autowired
    public FetchBeneficiariesService(MasterRepository masterRepository, PaymentModalityRepository paymentModalityRepository) {
        this.masterRepository = masterRepository;
        this.paymentModalityRepository = paymentModalityRepository;
    }

    /**
     * The payee's record, or empty if the payee isn't registered with this institution. An unknown payee was answered
     * 200 with its identity echoed back, which looked registered (PHEE-506).
     */
    public Optional<FetchBeneficiariesResponseDTO> fetchBeneficiary(String payeeIdentity, String registeringInstitutionId) {
        Optional<IdentityDetails> identity = masterRepository.findByPayeeIdentityAndRegisteringInstitutionId(payeeIdentity,
                registeringInstitutionId);
        if (identity.isEmpty()) {
            return Optional.empty();
        }
        // as in fetchAllBeneficiaries: an identity without a payment modality is returned with empty modality fields
        PaymentModalityDetails paymentModalityDetails = paymentModalityRepository.findByMasterId(identity.get().getMasterId()).stream()
                .findFirst().orElseGet(PaymentModalityDetails::new);
        return Optional.of(new FetchBeneficiariesResponseDTO(registeringInstitutionId, payeeIdentity, paymentModalityDetails.getModality(),
                paymentModalityDetails.getDestinationAccount(), paymentModalityDetails.getInstitutionCode()));
    }

    public Page<FetchBeneficiariesResponseDTO> fetchAllBeneficiaries(int page, int pageSize, String registeringInstitutionId) {
        Pageable pageRequest = PageRequest.of(page, pageSize);

        Page<IdentityDetails> identityPage = masterRepository.findByRegisteringInstitutionId(registeringInstitutionId, pageRequest);

        return identityPage.map(identityDetails -> {
            PaymentModalityDetails paymentModalityDetails = null;
            if (identityDetails != null) {
                List<PaymentModalityDetails> paymentModalities = paymentModalityRepository.findByMasterId(identityDetails.getMasterId());
                if (!paymentModalities.isEmpty()) {
                    paymentModalityDetails = paymentModalities.get(0);
                }
            }

            return new FetchBeneficiariesResponseDTO(registeringInstitutionId,
                    identityDetails != null ? identityDetails.getPayeeIdentity() : null,
                    paymentModalityDetails != null ? paymentModalityDetails.getModality() : null,
                    paymentModalityDetails != null ? paymentModalityDetails.getDestinationAccount() : null,
                    paymentModalityDetails != null ? paymentModalityDetails.getInstitutionCode() : null);
        });
    }

}
