package org.mifos.identityaccountmapper.util;

public enum PaymentModalityEnum {

    // The GovStack Payments BB codes (spec 7.1): 00 bank account, 01 mobile money, 02 voucher, 03 digital wallet, 04
    // proxy. 02 and 04 were the other way round (PHEE-482); V5 swaps the codes already stored.
    ACCOUNT_ID("00"), MSISDN("01"), VOUCHER("02"), WALLET_ID("03"), VIRTUAL_ADDRESS("04");

    private final String value;

    PaymentModalityEnum(String value) {
        this.value = value;
    }

    public static String getValueByKey(String key) {
        for (PaymentModalityEnum pair : values()) {
            if (pair.name().equalsIgnoreCase(key)) {
                return pair.getValue();
            }
        }
        return null;
    }

    public static String getKeyByValue(String value) {
        for (PaymentModalityEnum pair : values()) {
            if (pair.getValue().equalsIgnoreCase(value)) {
                return pair.name();
            }
        }
        return null;
    }

    public String getValue() {
        return this.value;
    }
}
