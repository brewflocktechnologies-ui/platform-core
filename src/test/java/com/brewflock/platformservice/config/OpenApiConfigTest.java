package com.brewflock.platformservice.config;

import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiConfigTest {

    @Test
    void platformServiceOpenApi_hasExpectedInfo() {
        OpenAPI openApi = new OpenApiConfig().platformServiceOpenApi();

        assertEquals("Platform Service - Allocation API", openApi.getInfo().getTitle());
        assertEquals("2.0.0", openApi.getInfo().getVersion());
    }
}
