package com.brewflock.platformservice.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI platformServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Platform Service - Allocation API")
                .version("1.0.0")
                .description("Chatwoot allocation engine"));
    }

    /**
     * The API returns java.time.LocalDateTime values such as 2026-12-09T12:00:00.479622 (no timezone).
     * springdoc documents them as format "date-time", which means RFC 3339 and requires a timezone, so a
     * contract test (Microcks) rejects the real responses. Document them as plain strings instead.
     */
    @Bean
    OpenApiCustomizer localDateTimeAsPlainString() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            for (Schema<?> schema : openApi.getComponents().getSchemas().values()) {
                if (schema.getProperties() == null) {
                    continue;
                }
                for (Schema<?> property : schema.getProperties().values()) {
                    if ("date-time".equals(property.getFormat())) {
                        property.setFormat(null);
                        property.setDescription("ISO-8601 local date-time without timezone");
                    }
                }
            }
        };
    }
}