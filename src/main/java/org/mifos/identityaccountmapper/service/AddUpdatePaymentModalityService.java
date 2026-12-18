package org.mifos.identityaccountmapper.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.mifos.connector.common.channel.dto.PhErrorDTO;
import org.mifos.identityaccountmapper.data.BeneficiaryDTO;
import org.mifos.identityaccountmapper.data.BeneficiaryOutcome;
import org.mifos.identityaccountmapper.data.CallbackRequestDTO;
import org.mifos.identityaccountmapper.data.RequestDTO;
import org.mifos.identityaccountmapper.domain.ErrorTracking;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException;
import org.mifos.identityaccountmapper.exception.PayeeIdentityException;
import org.mifos.identityaccountmapper.repository.ErrorTrackingRepository;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mifos.identityaccountmapper.util.LogSafe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AddUpdatePaymentModalityService {

    private final MasterRepository masterRepository;
    private final ErrorTrackingRepository errorTrackingRepository;
    private final PaymentModalityRepository paymentModalityRepository;
    private final SendCallbackService sendCallbackService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private static final Logger logger = LoggerFactory.getLogger(AddUpdatePaymentModalityService.class);
    @Autowired
    private BeneficiaryValidator beneficiaryValidator;
    @Autowired
    private PayeeModalityCache payeeModalityCache;

    @Autowired
    public AddUpdatePaymentModalityService(MasterRepository masterRepository, ErrorTrackingRepository errorTrackingRepository,
            PaymentModalityRepository paymentModalityRepository, SendCallbackService sendCallbackService, ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
        this.masterRepository = masterRepository;
        this.errorTrackingRepository = errorTrackingRepository;
        this.paymentModalityRepository = paymentModalityRepository;
        this.sendCallbackService = sendCallbackService;
        this.objectMapper = objectMapper;
    }

    @Async("asyncExecutor")
    public void addPaymentModality(String callbackURL, RequestDTO requestBody, String registeringInstitutionId) {
        List<BeneficiaryDTO> beneficiaryList = requestBody.getBeneficiaries() == null ? List.of() : requestBody.getBeneficiaries();
        List<ErrorTracking> errorTrackingsList = new ArrayList<>();
        int processed = 0;
        try {
            for (BeneficiaryDTO beneficiary : beneficiaryList) {
                validateAndAddPaymentModality(beneficiary, requestBody.getRequestID(), errorTrackingsList, registeringInstitutionId);
                processed++;
            }
        } catch (RuntimeException e) {
            // an exception here was lost (@Async) and no callback came: the beneficiaries not yet processed fail
            logger.error("Adding payment modalities for request {} failed: {}", requestBody.getRequestID(), e.getClass().getName());
            for (BeneficiaryDTO beneficiary : beneficiaryList.subList(processed, beneficiaryList.size())) {
                errorTrackingsList.add(new ErrorTracking(requestBody.getRequestID(), beneficiary.getPayeeIdentity(),
                        beneficiary.getPaymentModality(), "Could not add the payment modality"));
            }
        }
        sendCallback(errorTrackingsList, requestBody.getRequestID(), callbackURL);
    }

    /**
     * Updates the request's beneficiaries' payment modalities. The callback, if there is a callback URL, lists the ones
     * that failed, and so does the outcome, for the response body (PHEE-473).
     *
     * @throws CallbackNotDeliveredException
     *             if a callback URL was given and the callback couldn't be delivered
     */
    public BeneficiaryOutcome updatePaymentModality(String callbackURL, RequestDTO requestBody, String registeringInstitutionId) {
        PhErrorDTO phErrorDTO = beneficiaryValidator.validateCreateBeneficiary(requestBody);
        if (phErrorDTO != null) {
            return BeneficiaryOutcome.refused(phErrorDTO);
        }
        List<BeneficiaryDTO> beneficiaryList = requestBody.getBeneficiaries() == null ? List.of() : requestBody.getBeneficiaries();
        List<ErrorTracking> errorTrackingsList = new ArrayList<>();

        validateAndUpdatePaymentModality(beneficiaryList, requestBody, errorTrackingsList, registeringInstitutionId);
        CallbackRequestDTO callbackRequest = sendCallbackService.createRequestBody(errorTrackingsList, requestBody.getRequestID());
        String body;
        try {
            body = objectMapper.writeValueAsString(callbackRequest);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the update callback for request {}", requestBody.getRequestID(), e);
            body = null;
        }
        sendCallbackService.deliverIfRequested(callbackRequest, body, callbackURL);
        return BeneficiaryOutcome.processed(callbackRequest);
    }

    private void sendCallback(List<ErrorTracking> errorTrackingList, String requestId, String callbackURL) {
        CallbackRequestDTO callbackRequest = sendCallbackService.createRequestBody(errorTrackingList, requestId);

        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(callbackRequest), callbackURL);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the payment modality callback for request {}", requestId, e);
        }
    }

    private void validateAndUpdatePaymentModality(List<BeneficiaryDTO> beneficiaryList, RequestDTO request,
            List<ErrorTracking> errorTrackingList, String registeringInstitutionId) {
        beneficiaryList.stream().forEach(beneficiary -> {
            String requestID = request.getRequestID();
            Boolean beneficiaryExists = validateBeneficiary(beneficiary, requestID, errorTrackingList, registeringInstitutionId);
            updateModalityDetails(beneficiary, beneficiaryExists, errorTrackingList, requestID, beneficiary.getPayeeIdentity(),
                    registeringInstitutionId);
        });
    }

    /**
     * Updates the given fields of the payee's modality: the read and the save are one transaction (#24: the
     * {@code @Transactional} here was self-invoked, so it had no effect). A failure is recorded after the rollback, so
     * its error row is kept.
     */
    public void updateModalityDetails(BeneficiaryDTO beneficiary, Boolean beneficiaryExists, List<ErrorTracking> errorTrackingList,
            String requestID, String payeeIdentity, String registeringInstitutionId) {
        if (!beneficiaryExists) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(status -> {
                PaymentModalityDetails paymentModality = fetchPaymentModalityDetails(beneficiary, registeringInstitutionId);
                // only the fields given: an update without paymentModality set the stored one to null (PHEE-506)
                if (beneficiary.getPaymentModality() != null) {
                    paymentModality.setModality(beneficiary.getPaymentModality());
                }
                if (beneficiary.getFinancialAddress() != null) {
                    paymentModality.setDestinationAccount(beneficiary.getFinancialAddress());
                }
                if (beneficiary.getBankingInstitutionCode() != null) {
                    paymentModality.setInstitutionCode(beneficiary.getBankingInstitutionCode());
                }
                paymentModalityRepository.save(paymentModality);
            });
            payeeModalityCache.evict(payeeIdentity, registeringInstitutionId);
        } catch (RuntimeException e) {
            saveError(requestID, beneficiary, reasonFor(e, "Could not update the payment modality"), errorTrackingList);
            logger.error("Could not update the modality for request {}: {}", requestID, e.getClass().getName());
        }
    }

    private void validateAndAddPaymentModality(BeneficiaryDTO beneficiary, String requestID, List<ErrorTracking> errorTrackingList,
            String registeringInstitutionId) {
        Boolean beneficiaryExists = validateBeneficiary(beneficiary, requestID, errorTrackingList, registeringInstitutionId);
        addModalityDetails(beneficiary, beneficiaryExists, errorTrackingList, requestID, beneficiary.getPayeeIdentity(),
                registeringInstitutionId);
    }

    /**
     * Sets the payee's modality if none is set: the read, the check and the save are one transaction (#24: the
     * {@code @Transactional} here was self-invoked, so it had no effect). A failure, or a modality already set, is
     * recorded after the transaction, so its error row is kept. The write is conditional (set only where no modality is
     * set): two adds for the same payee at the same moment both passed the read's check, both callers were told they
     * succeeded, and the later save silently won. Now one sets the modality and the other gets "already registered"
     * (PHEE-505).
     */
    public void addModalityDetails(BeneficiaryDTO beneficiary, Boolean beneficiaryExists, List<ErrorTracking> errorTrackingList,
            String requestID, String payeeIdentity, String registeringInstitutionId) {
        if (!beneficiaryExists) {
            return;
        }
        try {
            Boolean added = transactionTemplate.execute(status -> {
                PaymentModalityDetails paymentModality = fetchPaymentModalityDetails(beneficiary, registeringInstitutionId);
                if (paymentModality.getModality() != null) {
                    return false;
                }
                return paymentModalityRepository.setModalityIfUnset(paymentModality.getId(), beneficiary.getPaymentModality(),
                        beneficiary.getFinancialAddress(), beneficiary.getBankingInstitutionCode()) == 1;
            });
            if (Boolean.TRUE.equals(added)) {
                payeeModalityCache.evict(payeeIdentity, registeringInstitutionId);
            } else {
                saveError(requestID, beneficiary, "Beneficiary already registered with other Modality", errorTrackingList);
            }
        } catch (RuntimeException e) {
            saveError(requestID, beneficiary, reasonFor(e, "Could not add the payment modality"), errorTrackingList);
            logger.error("Could not add the modality for request {}: {}", requestID, e.getClass().getName());
        }
    }

    /**
     * The failure reason for the callback: this service's own messages as they are, anything else (a database error,
     * whose message can hold SQL and the payee's values) as {@code fallback}.
     */
    private static String reasonFor(RuntimeException e, String fallback) {
        return e instanceof PayeeIdentityException || e instanceof IllegalStateException ? e.getMessage() : fallback;
    }

    private PaymentModalityDetails fetchPaymentModalityDetails(BeneficiaryDTO beneficiary, String registeringInstitutionId) {
        // the callers record any exception as this beneficiary's error; catching PayeeIdentityException here and
        // carrying on dereferenced the null identity instead
        IdentityDetails identityDetails = masterRepository
                .findByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(), registeringInstitutionId)
                .orElseThrow(() -> PayeeIdentityException.payeeIdentityNotFound(beneficiary.getPayeeIdentity()));
        return paymentModalityRepository.findByMasterId(identityDetails.getMasterId()).stream().findFirst().orElseThrow(
                () -> new IllegalStateException("No payment modality registered for " + LogSafe.mask(beneficiary.getPayeeIdentity())));
    }

    private Boolean validateBeneficiary(BeneficiaryDTO beneficiary, String requestID, List<ErrorTracking> errorTrackingList,
            String registeringInstitutionId) {
        Boolean beneficiaryExists = masterRepository.existsByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(),
                registeringInstitutionId);
        if (!beneficiaryExists) {
            saveError(requestID, beneficiary, "Beneficiary is not registered", errorTrackingList);
        } else if (!beneficiaryValidator.validateBankingInstitutionCode(beneficiary.getPaymentModality(),
                beneficiary.getBankingInstitutionCode())) {
            ErrorTracking errorTracking = new ErrorTracking(requestID, beneficiary.getPayeeIdentity(), beneficiary.getPaymentModality(),
                    "Banking Institution Code Invalid");
            errorTrackingList.add(errorTracking);
            beneficiaryExists = false;

        } else if (!beneficiaryValidator.validatePaymentModality(beneficiary.getPaymentModality())) {
            ErrorTracking errorTracking = new ErrorTracking(requestID, beneficiary.getPayeeIdentity(), beneficiary.getPaymentModality(),
                    "Payment Modality Invalid");
            errorTrackingList.add(errorTracking);
            beneficiaryExists = false;
        } else if (!beneficiaryValidator.validateFinancialAddress(beneficiary.getFinancialAddress())) {
            ErrorTracking errorTracking = new ErrorTracking(requestID, beneficiary.getPayeeIdentity(), beneficiary.getPaymentModality(),
                    "Financial Address Invalid");
            errorTrackingList.add(errorTracking);
            beneficiaryExists = false;
        } else {
            IdentityDetails identityDetails = masterRepository
                    .findByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(), registeringInstitutionId)
                    .orElseThrow(() -> PayeeIdentityException.payeeIdentityNotFound(beneficiary.getPayeeIdentity()));
            if (!identityDetails.getRegisteringInstitutionId().equals(registeringInstitutionId)) {
                saveError(requestID, beneficiary, "Registering Institution Id Mismatch", errorTrackingList);
                return false;
            }
        }
        return beneficiaryExists;
    }

    /** Lists the failure for the callback and records it in error_tracking, outside any beneficiary's transaction. */
    private void saveError(String requestID, BeneficiaryDTO beneficiary, String errorDescription, List<ErrorTracking> errorTrackingList) {
        try {
            ErrorTracking errorTracking = new ErrorTracking(requestID, beneficiary.getPayeeIdentity(), beneficiary.getPaymentModality(),
                    errorDescription);
            errorTrackingList.add(errorTracking);
            this.errorTrackingRepository.save(errorTracking);
        } catch (RuntimeException e) {
            // the class only: a database message can hold the payee's values
            logger.error("Could not record a modality failure for request {}: {}", requestID, e.getClass().getName());
        }
    }
}
