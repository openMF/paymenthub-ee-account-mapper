package org.mifos.identityaccountmapper.repository;

import java.util.List;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentModalityRepository
        extends JpaRepository<PaymentModalityDetails, Long>, JpaSpecificationExecutor<PaymentModalityDetails> {
    // IdentityDetails findByMasterId(Long masterId);

    List<PaymentModalityDetails> findByMasterId(String masterID);

    /**
     * Sets the row's modality only if none is set, and the account and institution code where given: the check and
     * the write are one statement, so of two adds for the same payee at the same moment only one changes the row
     * (PHEE-505). MySQL's UPDATE reads the latest committed row, so the second waits for the first and then finds the
     * modality set.
     *
     * @return the rows changed: 1 if this call set the modality, 0 if one was already set
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PaymentModalityDetails p SET p.modality = :modality,"
            + " p.destinationAccount = COALESCE(:destinationAccount, p.destinationAccount),"
            + " p.institutionCode = COALESCE(:institutionCode, p.institutionCode) WHERE p.id = :id AND p.modality IS NULL")
    int setModalityIfUnset(@Param("id") Long id, @Param("modality") String modality,
            @Param("destinationAccount") String destinationAccount, @Param("institutionCode") String institutionCode);
}
