package uz.zyrak.payment.payme;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.zyrak.payment.payme.PaymeDtos.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/payment/payme")
@RequiredArgsConstructor
public class PaymeController {

    private final PaymeTransactionService service;
    private final ObjectMapper objectMapper;

    @PostMapping
    public ResponseEntity<PaymeRpcResponse> handle(@RequestBody String rawBody) {
        PaymeRpcRequest req = null;
        try {
            req = objectMapper.readValue(rawBody, PaymeRpcRequest.class);
        } catch (Exception e) {
            log.warn("[Payme] Failed to parse request: {}", e.getMessage());
            return ok(PaymeRpcResponse.error(
                    PaymeErrorCode.PARSE_ERROR,
                    "So'rovni tahlil qilib bo'lmadi",
                    "Ошибка разбора запроса",
                    "Parse error",
                    null, null));
        }

        String method = req.method();
        Integer id    = req.id();
        log.info("[Payme] method={} id={}", method, id);

        try {
            Object result = switch (method) {
                case "CheckPerformTransaction" -> {
                    var params = objectMapper.convertValue(req.params(), CheckPerformParams.class);
                    yield service.checkPerformTransaction(params);
                }
                case "CreateTransaction" -> {
                    var params = objectMapper.convertValue(req.params(), CreateParams.class);
                    yield service.createTransaction(params);
                }
                case "PerformTransaction" -> {
                    var params = objectMapper.convertValue(req.params(), PerformParams.class);
                    yield service.performTransaction(params);
                }
                case "CancelTransaction" -> {
                    var params = objectMapper.convertValue(req.params(), CancelParams.class);
                    yield service.cancelTransaction(params);
                }
                case "CheckTransaction" -> {
                    var params = objectMapper.convertValue(req.params(), CheckParams.class);
                    yield service.checkTransaction(params);
                }
                case "GetStatement" -> {
                    var params = objectMapper.convertValue(req.params(), StatementParams.class);
                    List<StatementTransaction> txList = service.getStatement(params);
                    yield Map.of("transactions", txList);
                }
                default -> throw new PaymeDtos.PaymeException(
                        PaymeErrorCode.METHOD_NOT_FOUND,
                        "Metod topilmadi",
                        "Метод не найден",
                        "Method not found"
                );
            };

            log.info("[Payme] method={} id={} → success", method, id);
            return ok(PaymeRpcResponse.result(result, id));

        } catch (PaymeDtos.PaymeException ex) {
            log.warn("[Payme] method={} id={} → error code={} msg={}",
                    method, id, ex.getCode(), ex.getMessageEn());
            return ok(PaymeRpcResponse.error(
                    ex.getCode(),
                    ex.getMessageUz(),
                    ex.getMessageRu(),
                    ex.getMessageEn(),
                    ex.getData(),
                    id));
        } catch (Exception ex) {
            log.error("[Payme] method={} id={} → unexpected error: {}", method, id, ex.getMessage(), ex);
            return ok(PaymeRpcResponse.error(
                    PaymeErrorCode.SYSTEM_ERROR,
                    "Tizim xatosi",
                    "Системная ошибка",
                    "System error",
                    null, id));
        }
    }

    private ResponseEntity<PaymeRpcResponse> ok(PaymeRpcResponse response) {
        return ResponseEntity.ok(response);
    }
}
