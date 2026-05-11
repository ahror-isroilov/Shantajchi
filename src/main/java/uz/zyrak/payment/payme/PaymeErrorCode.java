package uz.zyrak.payment.payme;

public final class PaymeErrorCode {

    private PaymeErrorCode() {}

    public static final int INVALID_AMOUNT          = -31001;
    public static final int TRANSACTION_NOT_FOUND   = -31003;
    public static final int CANNOT_CANCEL_PERFORMED = -31007;
    public static final int CANNOT_PERFORM          = -31008;
    public static final int ACCOUNT_NOT_FOUND       = -31050;
    public static final int PARSE_ERROR             = -32700;
    public static final int METHOD_NOT_FOUND        = -32601;
    public static final int INSUFFICIENT_PRIVILEGES = -32504;
    public static final int SYSTEM_ERROR            = -32400;
}
