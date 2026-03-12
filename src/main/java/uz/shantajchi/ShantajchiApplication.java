package uz.shantajchi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class ShantajchiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShantajchiApplication.class, args);
    }

}
