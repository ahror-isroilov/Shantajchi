package uz.zyrak.payment.payme;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PaymeDtos {

    private PaymeDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaymeRpcRequest(
            @JsonProperty("method") String method,
            @JsonProperty("params") JsonNode params,
            @JsonProperty("id") Integer id
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymeRpcResponse(String jsonrpc, Object result, PaymeError error, Integer id) {

        public static PaymeRpcResponse result(Object result, Integer id) {
            return new PaymeRpcResponse("2.0", result, null, id);
        }

        public static PaymeRpcResponse error(int code, String uz, String ru, String en,
                                             String data, Integer id) {
            Map<String, String> message = new LinkedHashMap<>();
            message.put("uz", uz);
            message.put("ru", ru);
            message.put("en", en);
            return new PaymeRpcResponse("2.0", null, new PaymeError(code, message, data), id);
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        public record PaymeError(int code, Map<String, String> message, String data) {}
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckPerformParams(long amount, Map<String, String> account) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateParams(String id, long time, long amount, Map<String, String> account) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PerformParams(String id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CancelParams(String id, Integer reason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckParams(String id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatementParams(long from, long to) {}

    public record CheckPerformResult(
            boolean allow,
            Detail detail
    ) {
        public record Detail(
                @JsonProperty("receipt_type") int receiptType,
                List<DetailItem> items
        ) {}

        public record DetailItem(
                String title,
                long price,
                int count,
                String code,
                @JsonProperty("package_code") String packageCode,
                @JsonProperty("vat_percent") int vatPercent,
                int units
        ) {}
    }

    public record CreateTransactionResult(
            @JsonProperty("create_time") long createTime,
            String transaction,
            int state
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TransactionResult(
            @JsonProperty("create_time") long createTime,
            @JsonProperty("perform_time") long performTime,
            @JsonProperty("cancel_time") long cancelTime,
            String transaction,
            int state,
            Integer reason
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StatementTransaction(
            String id,
            long time,
            long amount,
            Map<String, String> account,
            @JsonProperty("create_time") long createTime,
            @JsonProperty("perform_time") long performTime,
            @JsonProperty("cancel_time") long cancelTime,
            String transaction,
            int state,
            Integer reason
    ) {}

    public static class PaymeException extends RuntimeException {
        private final int code;
        private final String messageUz;
        private final String messageRu;
        private final String messageEn;
        private final String data;

        public PaymeException(int code, String uz, String ru, String en) {
            super(en);
            this.code = code;
            this.messageUz = uz;
            this.messageRu = ru;
            this.messageEn = en;
            this.data = null;
        }

        public PaymeException(int code, String uz, String ru, String en, String data) {
            super(en);
            this.code = code;
            this.messageUz = uz;
            this.messageRu = ru;
            this.messageEn = en;
            this.data = data;
        }

        public int getCode() { return code; }
        public String getMessageUz() { return messageUz; }
        public String getMessageRu() { return messageRu; }
        public String getMessageEn() { return messageEn; }
        public String getData() { return data; }
    }
}
