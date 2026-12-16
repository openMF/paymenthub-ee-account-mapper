package org.mifos.identityaccountmapper.api.implementation;

import static org.mifos.identityaccountmapper.util.AccountMapperEnum.FAILED_RESPONSE_CODE;
import static org.mifos.identityaccountmapper.util.AccountMapperEnum.FAILED_RESPONSE_MESSAGE;
import static org.mifos.identityaccountmapper.util.AccountMapperEnum.SUCCESS_RESPONSE_CODE;
import static org.mifos.identityaccountmapper.util.AccountMapperEnum.SUCCESS_RESPONSE_MESSAGE;

import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.concurrent.ExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.mifos.identityaccountmapper.api.definition.UpdatePaymentModalityApi;
import org.mifos.identityaccountmapper.data.BeneficiaryOutcome;
import org.mifos.identityaccountmapper.data.BeneficiaryResponseDTO;
import org.mifos.identityaccountmapper.data.RequestDTO;
import org.mifos.identityaccountmapper.data.ResponseDTO;
import org.mifos.identityaccountmapper.exception.CallbackNotDeliveredException;
import org.mifos.identityaccountmapper.service.AddUpdatePaymentModalityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
public class UpdatePaymentModalityApiController implements UpdatePaymentModalityApi {

    @Autowired
    AddUpdatePaymentModalityService addUpdatePaymentModalityService;

    @Override
    public ResponseEntity<?> updatePaymentModality(String callbackURL, String registeringInstitutionId, RequestDTO requestBody)
            throws ExecutionException, InterruptedException, JsonProcessingException {
        BeneficiaryOutcome outcome;
        try {
            // the validation error was discarded and the request answered 202, with no callback (PHEE-505)
            outcome = addUpdatePaymentModalityService.updatePaymentModality(callbackURL, requestBody, registeringInstitutionId);
            if (outcome.error() != null) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(outcome.error());
            }
        } catch (CallbackNotDeliveredException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(e.callback());
        } catch (Exception e) {
            log.error("Updating payment modalities for request {} failed: {}", requestBody.getRequestID(), e.getClass().getName());
            ResponseDTO responseDTO = new ResponseDTO(FAILED_RESPONSE_CODE.getValue(), FAILED_RESPONSE_MESSAGE.getValue(),
                    requestBody.getRequestID());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(responseDTO);
        }
        // the failed cases are in the body too, so a caller without a callback URL learns them (PHEE-473)
        BeneficiaryResponseDTO responseDTO = new BeneficiaryResponseDTO(SUCCESS_RESPONSE_CODE.getValue(),
                SUCCESS_RESPONSE_MESSAGE.getValue(), requestBody.getRequestID(), outcome.result());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(responseDTO);
    }
}
