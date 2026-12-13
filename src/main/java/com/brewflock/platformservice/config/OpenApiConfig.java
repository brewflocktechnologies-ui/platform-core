package com.brewflock.platformservice.config;

import com.brewflock.platformservice.tenant.CurrentTenant;
import com.brewflock.platformservice.tenant.HeaderTenantResolver;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import org.springdoc.core.customizers.OperationCustomizer;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

@Configuration
public class OpenApiConfig {

    /** Documents @CurrentTenant as the header it is read from, on operations that do not say so themselves. */
    @Bean
    OperationCustomizer tenantHeader() {
        return (operation, handler) -> {
            boolean tenantScoped = Arrays.stream(handler.getMethodParameters())
                    .anyMatch(parameter -> parameter.hasParameterAnnotation(CurrentTenant.class));
            if (tenantScoped) {
                if (operation.getParameters() != null) {
                    operation.getParameters().removeIf(p -> "query".equals(p.getIn()) && "tenantId".equals(p.getName()));
                }
                if (operation.getParameters() == null
                        || operation.getParameters().stream().noneMatch(p -> HeaderTenantResolver.HEADER.equals(p.getName()))) {
                    operation.addParametersItem(new HeaderParameter().name(HeaderTenantResolver.HEADER)
                            .required(true).description("Tenant key").schema(new StringSchema()));
                }
            }
            return operation;
        };
    }

    @Bean
    OpenAPI platformServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Platform Service - Allocation API")
                .version("2.0.0")
                .description("Assigns support conversations to agents, per tenant and inbox"));
    }
}
