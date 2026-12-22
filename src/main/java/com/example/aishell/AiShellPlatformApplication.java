package com.example.aishell;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AiShellPlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiShellPlatformApplication.class, args);
    }
}
