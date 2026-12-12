package com.brewflock.platformservice.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI platformServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Platform Service - Allocation API")
                .version("2.0.0")
                .description("Assigns support conversations to agents, per tenant and inbox"));
    }
}
