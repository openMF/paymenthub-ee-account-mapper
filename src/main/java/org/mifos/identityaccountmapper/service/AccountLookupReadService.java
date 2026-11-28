package org.mifos.identityaccountmapper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import org.mifos.identityaccountmapper.data.AccountLookupResponseDTO;
import org.mifos.identityaccountmapper.service.PayeeModalityCache.PayeeModalities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AccountLookupReadService {

    private final PayeeModalityCache payeeModalityCache;
    private final SendCallbackService sendCallbackService;
    private final ObjectMapper objectMapper;
    private static final Logger logger = LoggerFactory.getLogger(AccountLookupReadService.class);

    @Autowired
    public AccountLookupReadService(PayeeModalityCache payeeModalityCache, SendCallbackService sendCallbackService,
            ObjectMapper objectMapper) {
        this.payeeModalityCache = payeeModalityCache;
        this.sendCallbackService = sendCallbackService;
        this.objectMapper = objectMapper;
    }

    /**
     * Builds the response for this request from the payee's (cached) modalities; throws if the payee isn't registered.
     * It used to send the error itself, as a bare JSON string the caller couldn't correlate; the caller sends a lookup
     * response with the requestId instead (PHEE-505).
     */
    public AccountLookupResponseDTO lookup(String payeeIdentity, String callbackURL, String requestId, String registeringInstitutionId,
            Boolean isValidated) {
        PayeeModalities payee = payeeModalityCache.find(payeeIdentity, registeringInstitutionId);
        return new AccountLookupResponseDTO(requestId, payee.payeeIdentity(), new ArrayList<>(payee.paymentModalities()), isValidated);
    }
}
