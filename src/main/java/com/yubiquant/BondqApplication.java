package com.yubiquant;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
@OpenAPIDefinition(info = @Info(title = "BONDQ", version = "1.0.0",
        description = "Deterministic bond pricing: schedules, price/yield, risk, curves, demand elasticity, audit and replay"))
public class BondqApplication {
    public static void main(String[] args) {
        DotenvLoader.loadIfPresent(true);
        SpringApplication.run(BondqApplication.class, args);
    }
}
