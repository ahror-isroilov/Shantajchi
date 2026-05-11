package uz.zyrak.payment.payme;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class PaymeWebConfig implements WebMvcConfigurer {

    private final PaymeAuthInterceptor paymeAuthInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(paymeAuthInterceptor)
                .addPathPatterns("/api/payment/payme");
    }
}
