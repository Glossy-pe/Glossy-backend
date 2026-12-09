package com.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.r2dbc.config.EnableR2dbcAuditing;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync
@EnableScheduling
@EnableR2dbcAuditing
public class GlossyStarterRunApplication {

    public static void main(String[] args) {
        SpringApplication.run(GlossyStarterRunApplication.class, args);
    }
}