package com.brewflock.platformservice.config;

import com.brewflock.platformservice.tenant.CurrentTenant;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springframework.web.method.HandlerMethod;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiConfigTest {

    @Test
    void platformServiceOpenApi_hasExpectedInfo() {
        OpenAPI openApi = new OpenApiConfig().platformServiceOpenApi();

        assertEquals("Platform Service - Allocation API", openApi.getInfo().getTitle());
        assertEquals("2.0.0", openApi.getInfo().getVersion());
    }

    @SuppressWarnings("unused") // only its parameters are inspected
    public void scoped(@CurrentTenant UUID tenantId) {
        // never called
    }

    @SuppressWarnings("unused") // only its parameters are inspected
    public void open(UUID id) {
        // never called
    }

    private Operation customized(Operation operation, String handler) throws Exception {
        return new OpenApiConfig().tenantHeader()
                .customize(operation, new HandlerMethod(this, getClass().getMethod(handler, UUID.class)));
    }

    @Test
    void theTenantIsDocumentedAsAHeaderOnce() throws Exception {
        Operation bare = customized(new Operation(), "scoped");
        Operation withQuery = new Operation().addParametersItem(new Parameter().in("query").name("tenantId"))
                .addParametersItem(new Parameter().in("query").name("inboxId"));
        customized(withQuery, "scoped");
        customized(withQuery, "scoped");

        assertThat(bare.getParameters()).extracting(Parameter::getName).containsExactly("X-Tenant-Key");
        assertThat(withQuery.getParameters()).extracting(Parameter::getName).containsExactly("inboxId", "X-Tenant-Key");
    }

    @Test
    void operationsWithoutATenantAreLeftAlone() throws Exception {
        assertThat(customized(new Operation(), "open").getParameters()).isNull();
    }
}
