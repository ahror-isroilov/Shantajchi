package uz.zyrak.payment.payme;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@Component
@ConfigurationProperties(prefix = "payme")
@Getter
@Setter
public class PaymeProperties {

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
