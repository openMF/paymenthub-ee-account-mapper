package org.mifos.identityaccountmapper.zeebe;

public final class ZeebeVariables {

    private ZeebeVariables() {}

    public static final String ACCOUNT_LOOKUP_FAILED = "accountLookupFailed";
    public static final String PAYEE_PARTY_ID = "payeePartyId";
    public static final String PAYEE_PARTY_ID_TYPE = "payeePartyIdType";
    public static final String PARTY_LOOKUP_FSP_ID = "partyLookupFspId";
    public static final String ACCOUNT_LOOKUP = "account-lookup";
    public static final String BATCH_ACCOUNT_LOOKUP = "batchAccountLookup";
    public static final String BATCH_ACCOUNT_LOOKUP_RESPONSE = "batch-account-lookup-response";
    public static final String PARTY_LOOKUP_FAILED = "partyLookupFailed";
    /** Why a lookup failed, when it wasn't the payee: e.g. ACCOUNT_VALIDATION_UNAVAILABLE (PHEE-505). */
    public static final String ERROR_CODE = "errorCode";
    public static final String ERROR_DESCRIPTION = "errorDescription";

}
