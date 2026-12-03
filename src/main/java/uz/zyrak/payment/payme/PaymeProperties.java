package uz.zyrak.payment.payme;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
@ConfigurationProperties(prefix = "payme")
@Getter
@Setter
public class PaymeProperties {

    private static final String TEST_CHECKOUT_URL = "https://test.paycom.uz/";
    private static final String PROD_CHECKOUT_URL = "https://checkout.paycom.uz/";

    private String kassaId;
    private String key;
    private String testKey;
    private boolean testMode;
    private String checkoutUrl;
    private Map<String, Long> prices = new HashMap<>();
    private String mxikCode;
    private int units;
    private int vatPercent;
    private int receiptType;
    private String packageCode;

    /**
     * Fails startup on missing credentials. A blank active key would let any request with
     * {@code Authorization: Basic base64("Paycom:")} pass {@link PaymeAuthInterceptor}.
     */
    @PostConstruct
    void validate() {
        if (kassaId == null || kassaId.isBlank()) {
            throw new IllegalStateException("[Payme] PAYME_KASSA_ID is not set");
        }
        String active = activeKey();
        if (active == null || active.isBlank()) {
            throw new IllegalStateException("[Payme] " + (testMode ? "PAYME_TEST_KEY" : "PAYME_KEY")
                    + " is not set (PAYME_TEST_MODE=" + testMode + ")");
        }
        if (checkoutUrl == null || checkoutUrl.isBlank()) {
            checkoutUrl = testMode ? TEST_CHECKOUT_URL : PROD_CHECKOUT_URL;
        }
        log.info("[Payme] {} mode, checkout URL {}", testMode ? "TEST" : "PRODUCTION", checkoutUrl);
    }

    public String activeKey() {
        return testMode ? testKey : key;
    }

    /**
     * Builds a Payme hosted-checkout URL with {@code user_id} and {@code plan} packed into the
     * Base64 segment expected by the checkout host (test or production, depending on testMode).
     */
    public String buildCheckoutUrl(long telegramId, String plan, long amountTiyin) {
        String params = "m=" + kassaId
                + ";ac.user_id=" + telegramId
                + ";ac.plan=" + plan
                + ";a=" + amountTiyin;
        String encoded = Base64.getEncoder().encodeToString(params.getBytes(StandardCharsets.UTF_8));
        return checkoutUrl + encoded;
    }
}
