package com.brewflock.platformservice.tenant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.MethodParameter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class TenantWiringTest {

    @SuppressWarnings("unused") // only its parameters are inspected
    static void handler(@CurrentTenant UUID tenant, @CurrentTenant String key, UUID id) {
        // never called
    }

    @ParameterizedTest
    @CsvSource({"0,true", "1,false", "2,false"})
    void onlyAnAnnotatedUuidIsResolvedAsTheTenant(int index, boolean expected) throws Exception {
        List<HandlerMethodArgumentResolver> resolvers = new ArrayList<>();
        new TenantWebConfig(mock(TenantResolver.class)).addArgumentResolvers(resolvers);
        var method = TenantWiringTest.class.getDeclaredMethod("handler", UUID.class, String.class, UUID.class);

        assertThat(resolvers.getFirst().supportsParameter(new MethodParameter(method, index))).isEqualTo(expected);
    }

    @Test
    void theTenantSettingNeedsATransaction() {
        TenantSession session = new TenantSession(null);
        UUID tenant = UUID.randomUUID();

        assertThatThrownBy(() -> session.apply(tenant)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTenantIsActiveOnlyWithThatStatus() {
        UUID id = UUID.randomUUID();
        Tenant tenant = new Tenant(id, "acme", "SUSPENDED");

        assertThat(tenant.getId()).isEqualTo(id);
        assertThat(tenant.getTenantKey()).isEqualTo("acme");
        assertThat(tenant.getStatus()).isEqualTo("SUSPENDED");
        assertThat(tenant.isActive()).isFalse();
    }
}
