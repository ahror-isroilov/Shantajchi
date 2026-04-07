package uz.zyrak;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class ZyrakApplication {

    public static void main(String[] args) {
        SpringApplication.run(ZyrakApplication.class, args);
    }

}
