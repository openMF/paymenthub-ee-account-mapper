package org.mifos.identityaccountmapper.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.service.BeneficiaryValidator;

/** PHEE-482: each code means what the GovStack spec (7.1) says. */
class PaymentModalityEnumTest {

    @Test
    void theCodesFollowTheSpec() {
        assertThat(PaymentModalityEnum.ACCOUNT_ID.getValue()).isEqualTo("00");
        assertThat(PaymentModalityEnum.MSISDN.getValue()).isEqualTo("01");
        assertThat(PaymentModalityEnum.VOUCHER.getValue()).isEqualTo("02");
        assertThat(PaymentModalityEnum.WALLET_ID.getValue()).isEqualTo("03");
        assertThat(PaymentModalityEnum.VIRTUAL_ADDRESS.getValue()).isEqualTo("04");
        assertThat(PaymentModalityEnum.getValueByKey("VOUCHER")).isEqualTo("02");
        assertThat(PaymentModalityEnum.getKeyByValue("04")).isEqualTo("VIRTUAL_ADDRESS");
    }

    @Test
    void aVoucherOrAProxyNeedsNoBankCodeAndTheOthersDo() {
        BeneficiaryValidator validator = new BeneficiaryValidator();
        assertThat(validator.validateBankingInstitutionCode("02", "")).isTrue();
        assertThat(validator.validateBankingInstitutionCode("04", "")).isTrue();
        assertThat(validator.validateBankingInstitutionCode("00", "")).isFalse();
        assertThat(validator.validateBankingInstitutionCode("01", "")).isFalse();
        assertThat(validator.validateBankingInstitutionCode("03", "")).isFalse();
    }
}
