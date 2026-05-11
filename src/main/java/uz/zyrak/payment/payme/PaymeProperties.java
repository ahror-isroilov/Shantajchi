package uz.zyrak.payment.payme;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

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
}
