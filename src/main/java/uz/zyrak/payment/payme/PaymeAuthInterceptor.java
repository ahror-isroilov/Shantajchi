package uz.zyrak.payment.payme;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymeAuthInterceptor implements HandlerInterceptor {

    private final PaymeProperties props;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request,
                              HttpServletResponse response,
                              Object handler) throws Exception {
        String header = request.getHeader("Authorization");
        if (props.isEnabled() && header != null && header.startsWith("Basic ")) {
            String encoded = header.substring(6);
            try {
                String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
                int colon = decoded.indexOf(':');
                if (colon > 0) {
                    String login = decoded.substring(0, colon);
                    String password = decoded.substring(colon + 1);
                    if ("Paycom".equals(login) && props.activeKey().equals(password)) {
                        return true;
                    }
                }
            } catch (Exception e) {
                log.warn("[PaymeAuth] Failed to decode Authorization header: {}", e.getMessage());
            }
        }

        log.warn("[PaymeAuth] Unauthorized Payme request from {}", request.getRemoteAddr());
        writeError(response);
        return false;
    }

    private void writeError(HttpServletResponse response) throws Exception {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("uz", "Ruxsat berilmagan");
        message.put("ru", "Нет доступа");
        message.put("en", "Insufficient privileges");

        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", PaymeErrorCode.INSUFFICIENT_PRIVILEGES);
        error.put("message", message);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", error);

        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
