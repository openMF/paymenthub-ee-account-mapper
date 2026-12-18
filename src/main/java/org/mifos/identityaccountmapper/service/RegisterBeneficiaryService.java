package org.mifos.identityaccountmapper.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
import org.mifos.identityaccountmapper.repository.ErrorTrackingRepository;
import org.mifos.identityaccountmapper.repository.MasterRepository;
import org.mifos.identityaccountmapper.repository.PaymentModalityRepository;
import org.mifos.identityaccountmapper.util.LogSafe;
import org.mifos.identityaccountmapper.util.UniqueIDGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RegisterBeneficiaryService {

    private final MasterRepository masterRepository;
    private final ErrorTrackingRepository errorTrackingRepository;
    private final PaymentModalityRepository paymentModalityRepository;
    private final SendCallbackService sendCallbackService;
    private final ObjectMapper objectMapper;
    private static final Logger logger = LoggerFactory.getLogger(RegisterBeneficiaryService.class);
    private static final String ALREADY_REGISTERED = "Beneficiary already registered";
    @Autowired
    private BeneficiaryValidator beneficiaryValidator;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public RegisterBeneficiaryService(MasterRepository masterRepository, ErrorTrackingRepository errorTrackingRepository,
            PaymentModalityRepository paymentModalityRepository, SendCallbackService sendCallbackService, ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
        this.masterRepository = masterRepository;
        this.errorTrackingRepository = errorTrackingRepository;
        this.paymentModalityRepository = paymentModalityRepository;
        this.sendCallbackService = sendCallbackService;
        this.objectMapper = objectMapper;
    }

    /**
     * Registers the request's beneficiaries. The callback, if there is a callback URL, lists the ones that failed, and
     * so does the outcome, for the response body (PHEE-473).
     *
     * @throws CallbackNotDeliveredException
     *             if a callback URL was given and the callback couldn't be delivered
     */
    public BeneficiaryOutcome registerBeneficiary(String callbackURL, RequestDTO requestBody, String registeringInstitutionId) {
        PhErrorDTO phErrorDTO = beneficiaryValidator.validateCreateBeneficiary(requestBody);
        if (phErrorDTO != null) {
            return BeneficiaryOutcome.refused(phErrorDTO);
        }
        String requestID = requestBody.getRequestID();
        List<ErrorTracking> failures = new ArrayList<>();
        List<BeneficiaryDTO> beneficiaries = requestBody.getBeneficiaries() == null ? List.of() : requestBody.getBeneficiaries();
        for (BeneficiaryDTO beneficiary : beneficiaries) {
            registerOne(beneficiary, requestID, registeringInstitutionId, failures);
        }
        CallbackRequestDTO callbackRequest = sendCallbackService.createRequestBody(failures, requestID);
        String body;
        try {
            body = objectMapper.writeValueAsString(callbackRequest);
        } catch (JsonProcessingException e) {
            logger.error("Could not write the registration callback for request {}", requestID, e);
            body = null;
        }
        sendCallbackService.deliverIfRequested(callbackRequest, body, callbackURL);
        return BeneficiaryOutcome.processed(callbackRequest);
    }

    /**
     * Registers one beneficiary, or adds why not to {@code failures}, which the callback lists.
     *
     * <ul>
     * <li>A failed save was recorded in error_tracking but left out of the callback, so the caller was told the
     * beneficiary was registered (PHEE-505).</li>
     * <li>A missing payeeIdentity threw in a log line, the exception was swallowed, and the beneficiary was in neither
     * list (PHEE-505).</li>
     * <li>The identity and its modality are saved in one transaction: {@code @Transactional} on these private,
     * self-invoked methods had no effect, so an identity could be committed without its modality (PHEE-506).</li>
     * <li>A second registration of the same payee (a retry, or two at once) hits the UNIQUE index (V4) and is "already
     * registered" (PHEE-506).</li>
     * </ul>
     */
    private void registerOne(BeneficiaryDTO beneficiary, String requestID, String registeringInstitutionId, List<ErrorTracking> failures) {
        try {
            String problem = problemWith(beneficiary, registeringInstitutionId);
            if (problem != null) {
                fail(failures, requestID, beneficiary, problem);
                return;
            }
            transactionTemplate.executeWithoutResult(status -> {
                String masterId = UniqueIDGenerator.generateUniqueNumber(20);
                masterRepository.save(new IdentityDetails(masterId, registeringInstitutionId, LocalDateTime.now(ZoneId.systemDefault()),
                        beneficiary.getPayeeIdentity()));
                paymentModalityRepository.save(new PaymentModalityDetails(masterId, beneficiary.getFinancialAddress(),
                        beneficiary.getPaymentModality(), beneficiary.getBankingInstitutionCode()));
            });
        } catch (DataIntegrityViolationException e) {
            // a duplicate key is a second registration; a value too long is also a DataIntegrityViolation, so check
            if (registered(beneficiary, registeringInstitutionId)) {
                fail(failures, requestID, beneficiary, ALREADY_REGISTERED);
            } else {
                logger.error("Could not register payee {} for request {}: {}", LogSafe.mask(beneficiary.getPayeeIdentity()), requestID,
                        e.getClass().getName());
                fail(failures, requestID, beneficiary, "Could not register the beneficiary");
            }
        } catch (RuntimeException e) {
            // the class only: a database message can hold the payee's values
            logger.error("Could not register payee {} for request {}: {}", LogSafe.mask(beneficiary.getPayeeIdentity()), requestID,
                    e.getClass().getName());
            fail(failures, requestID, beneficiary, "Could not register the beneficiary");
        }
    }

    private boolean registered(BeneficiaryDTO beneficiary, String registeringInstitutionId) {
        try {
            return masterRepository.existsByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(),
                    registeringInstitutionId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Why the beneficiary can't be registered, or null if it can. */
    private String problemWith(BeneficiaryDTO beneficiary, String registeringInstitutionId) {
        if (!beneficiaryValidator.validatePayeeIdentity(beneficiary.getPayeeIdentity())) {
            return "Payee Identity Invalid";
        }
        if (masterRepository.existsByPayeeIdentityAndRegisteringInstitutionId(beneficiary.getPayeeIdentity(), registeringInstitutionId)) {
            return ALREADY_REGISTERED;
        }
        if (!beneficiaryValidator.validatePaymentModality(beneficiary.getPaymentModality())) {
            return "Payee Modality Invalid";
        }
        if (!beneficiaryValidator.validateBankingInstitutionCode(beneficiary.getPaymentModality(),
                beneficiary.getBankingInstitutionCode())) {
            return "Banking Institution Code Invalid";
        }
        if (!beneficiaryValidator.validateFinancialAddress(beneficiary.getFinancialAddress())) {
            return "Financial Address Invalid";
        }
        return null;
    }

    /** Lists the failure for the callback, and records it in error_tracking. */
    private void fail(List<ErrorTracking> failures, String requestID, BeneficiaryDTO beneficiary, String description) {
        // error_tracking.payee_identity is NOT NULL: a missing identity is recorded as empty
        String payeeIdentity = beneficiary.getPayeeIdentity() == null ? "" : beneficiary.getPayeeIdentity();
        ErrorTracking errorTracking = new ErrorTracking(requestID, payeeIdentity, beneficiary.getPaymentModality(), description);
        failures.add(errorTracking);
        try {
            errorTrackingRepository.save(errorTracking);
        } catch (RuntimeException e) {
            logger.error("Could not record a registration failure for request {}: {}", requestID, e.getClass().getName());
        }
    }
}
