package com.brewflock.platformservice.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import org.junit.jupiter.api.Test;
import org.springdoc.core.customizers.OpenApiCustomizer;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class OpenApiConfigTest {

    private static final String DATE_TIME = "date-time";
    private static final String EMAIL = "email";
    private static final String EXPECTED_DESCRIPTION = "ISO-8601 local date-time without timezone";

    private final OpenApiConfig config = new OpenApiConfig();

    @Test
    void platformServiceOpenApi_hasExpectedInfo() {
        OpenAPI openApi = config.platformServiceOpenApi();

        assertEquals("Platform Service - Allocation API", openApi.getInfo().getTitle());
        assertEquals("1.0.0", openApi.getInfo().getVersion());
        assertEquals("Chatwoot allocation engine", openApi.getInfo().getDescription());
    }

    @Test
    void customizer_doesNothing_whenComponentsAreMissing() {
        OpenAPI openApi = new OpenAPI();

        config.localDateTimeAsPlainString().customise(openApi);

        assertNull(openApi.getComponents());
    }

    @Test
    void customizer_doesNothing_whenSchemasAreMissing() {
        OpenAPI openApi = new OpenAPI().components(new Components());

        config.localDateTimeAsPlainString().customise(openApi);

        assertNull(openApi.getComponents().getSchemas());
    }

    @Test
    void customizer_skipsSchemasWithoutProperties() {
        Schema<?> noProperties = new Schema<>();
        OpenAPI openApi = openApiWith(Map.of("Empty", noProperties));

        config.localDateTimeAsPlainString().customise(openApi);

        assertNull(noProperties.getProperties());
    }

    @Test
    void customizer_rewritesDateTimeProperties_andLeavesOthersAlone() {
        Schema<?> createdAt = new StringSchema().format(DATE_TIME);
        Schema<?> email = new StringSchema().format(EMAIL);
        Schema<?> name = new StringSchema();

        Schema<Object> owner = new Schema<>();
        Map<String, Schema> properties = new HashMap<>();
        properties.put("createdAt", createdAt);
        properties.put(EMAIL, email);
        properties.put("name", name);
        owner.setProperties(properties);

        OpenApiCustomizer customizer = config.localDateTimeAsPlainString();
        assertNotNull(customizer);
        customizer.customise(openApiWith(Map.of("Owner", owner)));

        assertNull(createdAt.getFormat());
        assertEquals(EXPECTED_DESCRIPTION, createdAt.getDescription());
        assertEquals(EMAIL, email.getFormat());
        assertNull(email.getDescription());
        assertNull(name.getFormat());
        assertNull(name.getDescription());
    }

    private static OpenAPI openApiWith(Map<String, Schema<?>> schemas) {
        Components components = new Components();
        schemas.forEach(components::addSchemas);
        return new OpenAPI().components(components);
    }
}