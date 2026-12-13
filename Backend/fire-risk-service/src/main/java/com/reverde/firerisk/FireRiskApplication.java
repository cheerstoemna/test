package com.reverde.firerisk;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableFeignClients
public class FireRiskApplication {
    public static void main(String[] args) {
        SpringApplication.run(FireRiskApplication.class, args);
    }
}