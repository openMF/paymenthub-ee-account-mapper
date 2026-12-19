package org.mifos.identityaccountmapper.service;

import static org.mifos.identityaccountmapper.data.LookupErrors.ACCOUNT_VALIDATION_UNAVAILABLE;
import static org.mifos.identityaccountmapper.util.PaymentModalityEnum.getKeyByValue;
import static org.mifos.identityaccountmapper.util.PaymentModalityEnum.getValueByKey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.mifos.identityaccountmapper.config.LookupProperties;
import org.mifos.identityaccountmapper.data.AccountLookupResponseDTO;
import org.mifos.identityaccountmapper.data.BatchAccountLookupResponseDTO;
import org.mifos.identityaccountmapper.data.BeneficiaryDTO;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mifos.identityaccountmapper.util.LogSafe;
import org.mifos.identityaccountmapper.util.PaymentModalityEnum;
import org.mifos.pheeidaccountvalidatorimpl.service.AccountValidationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AccountLookupService {

    private final MasterRepository masterRepository;
    private final PaymentModalityRepository paymentModalityRepository;
    private final SendCallbackService sendCallbackService;
    private final ObjectMapper objectMapper;
    private final AccountLookupReadService accountLookupReadService;
    private final LookupProperties lookupProperties;
    @Autowired
    private ApplicationContext applicationContext;

    private static final Logger logger = LoggerFactory.getLogger(AccountLookupService.class);

    private static final String UNAVAILABLE_DESCRIPTION = "The account check could not reach the account management system;"
            + " nothing is known about the payees' accounts";

    @Autowired
    public AccountLookupService(MasterRepository masterRepository, PaymentModalityRepository paymentModalityRepository,
            SendCallbackService sendCallbackService, ObjectMapper objectMapper, AccountLookupReadService accountLookupReadService,
            LookupProperties lookupProperties) {
        this.masterRepository = masterRepository;
        this.paymentModalityRepository = paymentModalityRepository;
        this.sendCallbackService = sendCallbackService;
        this.objectMapper = objectMapper;
        this.accountLookupReadService = accountLookupReadService;
        this.lookupProperties = lookupProperties;
    }

    @Async("asyncExecutor")
    public void batchAccountLookup(String callbackURL, String requestId, List<BeneficiaryDTO> beneficiariesList,
            String registeringInstitutionId) {
        List<BeneficiaryDTO> accountLookupList = new ArrayList<>();
        BatchValidation batchValidation = new BatchValidation();
        try {
            for (BeneficiaryDTO beneficiary : beneficiariesList == null ? List.<BeneficiaryDTO>of() : beneficiariesList) {
                try {
                    lookUpForBatch(beneficiary, callbackURL, registeringInstitutionId, batchValidation).ifPresent(accountLookupList::add);
                } catch (RuntimeException e) {
                    // one beneficiary's failure left the whole batch without a callback (@Async lost it): it's left out
                    // of the found list, which the caller reads as "not found" (PHEE-505)
                    logger.error("Lookup of {} in batch {} failed: {}", LogSafe.mask(beneficiary.getPayeeIdentity()), requestId,
                            e.getClass().getName());
                }
            }
        } catch (RuntimeException e) {
            logger.error("Batch account lookup {} failed: {}", requestId, e.getClass().getName());
        }
        BatchAccountLookupResponseDTO batchAccountLookupResponse;
        if (batchValidation.amsUnavailable) {
            // a partial list read as "the rest have no account": bulk-processor reported every unchecked payee to the
            // source as not found and paid the rest. The whole lookup fails instead, so the caller can try again
            // (PHEE-505).
            logger.error("Batch account lookup {}: the account check couldn't reach the AMS; the lookup fails as {} ({} payees not "
                    + "checked)", requestId, ACCOUNT_VALIDATION_UNAVAILABLE, batchValidation.skipped + 1);
            batchAccountLookupResponse = new BatchAccountLookupResponseDTO(requestId, registeringInstitutionId, List.of(),
                    ACCOUNT_VALIDATION_UNAVAILABLE, UNAVAILABLE_DESCRIPTION);
        } else {
            batchAccountLookupResponse = new BatchAccountLookupResponseDTO(requestId, registeringInstitutionId, accountLookupList);
        }
        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(batchAccountLookupResponse), callbackURL);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the batch account lookup callback for {}", requestId, e);
        }
    }

    /** The beneficiary's registered modality, if it's registered (and validated, when validation is on). */
    private Optional<BeneficiaryDTO> lookUpForBatch(BeneficiaryDTO beneficiary, String callbackURL, String registeringInstitutionId,
            BatchValidation batchValidation) {
        Optional<IdentityDetails> identity = masterRepository.findByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(),
                registeringInstitutionId);
        if (identity.isEmpty()) {
            return Optional.empty();
        }
        List<PaymentModalityDetails> paymentModalities = paymentModalityRepository.findByMasterId(identity.get().getMasterId());
        if (paymentModalities.isEmpty()) {
            logger.warn("No payment modality registered for {}, leaving it out of the lookup",
                    LogSafe.mask(beneficiary.getPayeeIdentity()));
            return Optional.empty();
        }
        PaymentModalityDetails paymentModalityDetails = paymentModalities.get(0);
        if (lookupProperties.accountValidationEnabled()) {
            if (batchValidation.amsUnavailable) {
                batchValidation.skipped++;
                return Optional.empty();
            }
            // a record with no modality, or one that isn't a GovStack code, can't be checked (a batch has no caller's
            // modality to fall back on), so the payee is left out. The validator got a null modality, threw, and the
            // lookup read that as "the AMS is unavailable", so one such record failed the whole batch (PHEE-580)
            String modalityCode = toCode(paymentModalityDetails.getModality());
            if (modalityCode == null) {
                logger.warn("No known payment modality registered for {}, leaving it out of the lookup",
                        LogSafe.mask(beneficiary.getPayeeIdentity()));
                return Optional.empty();
            }
            Validation validation = validation(paymentModalityDetails, modalityCode, beneficiary.getPayeeIdentity(), callbackURL);
            if (validation == Validation.UNAVAILABLE) {
                batchValidation.amsUnavailable = true;
            }
            if (validation != Validation.VALID) {
                return Optional.empty();
            }
        }
        return Optional.of(new BeneficiaryDTO(beneficiary.getPayeeIdentity(), paymentModalityDetails.getModality(),
                paymentModalityDetails.getDestinationAccount(), paymentModalityDetails.getInstitutionCode()));
    }

    /**
     * Looks one payee up and calls back. Every failure now calls back too, with the lookup response the caller expects
     * (the requestId, the payee, no modality, not validated), which it reads as "lookup failed". An unregistered payee
     * threw inside {@code @Async}, so no callback came and the caller waited for ever (PHEE-505); an institution
     * mismatch sent plain text; a failure while sending was lost (PHEE-505).
     */
    @Async("asyncExecutor")
    public void accountLookup(String callbackURL, String payeeIdentity, String paymentModality, String requestId,
            String registeringInstitutionId) {
        try {
            Optional<IdentityDetails> identityDetails = masterRepository.findByPayeeIdentityAndRegisteringInstitutionId(payeeIdentity,
                    registeringInstitutionId);
            if (identityDetails.isEmpty() || !registeringInstitutionId.equals(identityDetails.get().getRegisteringInstitutionId())) {
                logger.info("Lookup {}: payee {} isn't registered with this institution", requestId, LogSafe.mask(payeeIdentity));
                sendLookupFailed(callbackURL, payeeIdentity, requestId);
                return;
            }
            Validation validation = lookupValidation(callbackURL, payeeIdentity, paymentModality, identityDetails.get());
            if (validation == Validation.UNAVAILABLE) {
                // "not validated" read as "this payee has no account"; it's "the AMS couldn't be asked" (PHEE-505)
                logger.warn("Lookup {}: the account check couldn't reach the AMS; calling back {}", requestId,
                        ACCOUNT_VALIDATION_UNAVAILABLE);
                sendLookupUnavailable(callbackURL, payeeIdentity, requestId);
                return;
            }
            sendAccountLookupCallback(callbackURL, validation == Validation.VALID, payeeIdentity, requestId, registeringInstitutionId);
        } catch (RuntimeException e) {
            logger.error("Lookup {} failed: {}", requestId, e.getClass().getName());
            sendLookupFailed(callbackURL, payeeIdentity, requestId);
        }
    }

    private void sendLookupFailed(String callbackURL, String payeeIdentity, String requestId) {
        try {
            sendCallbackService.sendCallback(
                    objectMapper.writeValueAsString(new AccountLookupResponseDTO(requestId, payeeIdentity, new ArrayList<>(), false)),
                    callbackURL);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the failed-lookup callback for {}", requestId, e);
        }
    }

    private void sendLookupUnavailable(String callbackURL, String payeeIdentity, String requestId) {
        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(new AccountLookupResponseDTO(requestId, payeeIdentity,
                    new ArrayList<>(), false, ACCOUNT_VALIDATION_UNAVAILABLE, UNAVAILABLE_DESCRIPTION)), callbackURL);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the lookup-unavailable callback for {}", requestId, e);
        }
    }

    /** Whether the payee's registered account passes the account check (true when the check is off). */
    public boolean accountlookupHelper(String callbackURL, String payeeIdentity, String paymentModality, IdentityDetails identityDetails) {
        return lookupValidation(callbackURL, payeeIdentity, paymentModality, identityDetails) == Validation.VALID;
    }

    /**
     * The account check's answer for the payee's registered account: valid (or the check is off), invalid (no modality,
     * an unknown modality, or the AMS says no), or unavailable (the AMS couldn't be asked).
     */
    Validation lookupValidation(String callbackURL, String payeeIdentity, String paymentModality, IdentityDetails identityDetails) {

        List<PaymentModalityDetails> paymentModalities = paymentModalityRepository.findByMasterId(identityDetails.getMasterId());
        if (paymentModalities.isEmpty()) {
            logger.warn("No payment modality registered for {}", LogSafe.mask(payeeIdentity));
            return Validation.INVALID;
        }
        String modalityCode = toCode(paymentModality);
        if (modalityCode == null) {
            // not a modality: "not validated", which the caller gets as a failed lookup, rather than a null to the
            // validator
            // the modality is the caller's query parameter: logged with only safe characters, so it can't forge log
            // lines
            logger.warn("Lookup for {}: unknown payment modality {}", LogSafe.mask(payeeIdentity), paymentModality == null ? null
                    : paymentModality.replaceAll("[^A-Za-z0-9_-]", "?").substring(0, Math.min(paymentModality.length(), 32)));
            return Validation.INVALID;
        }
        // One setting for both lookups (#148, decided 2026-12-04): the single lookup asked the validator whatever
        // account_validation_enabled said, which applied to the batch lookup only. It ships true, so the AMS account
        // check stays on by default; off, a registered payee counts as found, as in the batch lookup.
        if (!lookupProperties.accountValidationEnabled()) {
            return Validation.VALID;
        }
        return validation(paymentModalities.get(0), modalityCode, payeeIdentity, callbackURL);
    }

    /**
     * The validator's answer: valid, not valid, or not known because asking failed (the AMS down, a timeout, no
     * validator). A validator that answers null (the Mojaloop validator answers asynchronously) counts as not valid.
     */
    enum Validation {
        VALID, INVALID, UNAVAILABLE
    }

    /**
     * One batch's account checks. After the first check that can't reach the AMS, the rest of the batch isn't checked:
     * a hung AMS cost each payee the full read timeout, one after another, holding one of the few async threads for as
     * long (PHEE-505 review). The batch lookup then fails as a whole, {@code ACCOUNT_VALIDATION_UNAVAILABLE}.
     */
    static final class BatchValidation {

        boolean amsUnavailable;
        int skipped;
    }

    private Validation validation(PaymentModalityDetails paymentModalityDetails, String paymentModality, String payeeIdentity,
            String callbackURL) {
        AccountValidationService accountValidationService;
        try {
            accountValidationService = (AccountValidationService) this.applicationContext
                    .getBean(lookupProperties.accountValidatorConnector());
        } catch (NoSuchBeanDefinitionException ex) {
            logger.error("AccountValidationService bean not found: {}", lookupProperties.accountValidatorConnector(), ex);
            return Validation.UNAVAILABLE;
        }
        try {
            return Boolean.TRUE.equals(accountValidationService.validateAccount(paymentModalityDetails.getDestinationAccount(),
                    paymentModalityDetails.getInstitutionCode(), fetchPaymentModality(paymentModality), payeeIdentity, callbackURL))
                            ? Validation.VALID
                            : Validation.INVALID;
        } catch (Exception ex) {
            // the message says why (connection refused, TLS handshake ...); describe masks the identity in it
            logger.error("Error during account validation for {}: {}", LogSafe.mask(payeeIdentity), LogSafe.describe(ex, payeeIdentity));
            return Validation.UNAVAILABLE;
        }
    }

    public void sendAccountLookupCallback(String callbackURL, Boolean accountValidate, String payeeIdentity, String requestId,
            String registeringInstitutionId) {
        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(
                    accountLookupReadService.lookup(payeeIdentity, callbackURL, requestId, registeringInstitutionId, accountValidate)),
                    callbackURL);
        } catch (JsonProcessingException | RuntimeException e) {
            // the payee went between the check and the read (or a write failed): call back as a failed lookup
            logger.error("Lookup {} failed while answering: {}", requestId, e.getClass().getName());
            sendLookupFailed(callbackURL, payeeIdentity, requestId);
        }
    }

    public String fetchPaymentModality(String paymentModality) {
        return getKeyByValue(paymentModality);
    }

    /**
     * The modality as its code ("00".."04"): a code is kept, a name (MSISDN, WALLET_ID...) is converted. Only 00, 01
     * and 02 were recognised as codes, so 03 and 04 were looked up as names, and the validator got null (PHEE-505).
     */
    static String toCode(String paymentModality) {
        for (PaymentModalityEnum modality : PaymentModalityEnum.values()) {
            if (modality.getValue().equals(paymentModality)) {
                return paymentModality;
            }
        }
        return getValueByKey(paymentModality);
    }
}
