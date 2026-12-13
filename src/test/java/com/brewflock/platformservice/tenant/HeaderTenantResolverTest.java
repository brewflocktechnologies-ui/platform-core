package com.brewflock.platformservice.tenant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HeaderTenantResolverTest {
    private static final UUID TENANT_ID = UUID.randomUUID();

    @Mock
    private TenantRepository tenantRepository;
    @InjectMocks
    private HeaderTenantResolver resolver;

    private static MockHttpServletRequest request(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (key != null) {
            request.addHeader(HeaderTenantResolver.HEADER, key);
        }
        return request;
    }

    @Test
    void resolvesActiveTenantByKey() {
        when(tenantRepository.findByTenantKey("acme")).thenReturn(Optional.of(new Tenant(TENANT_ID, "acme", "ACTIVE")));

        assertThat(resolver.resolve(request(" acme "))).isEqualTo(TENANT_ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void missingOrBlankHeader_isRequiredError(String key) {
        MockHttpServletRequest request = request(key);

        assertThatThrownBy(() -> resolver.resolve(request)).isInstanceOf(TenantRequiredException.class);
        verifyNoInteractions(tenantRepository);
    }

    @Test
    void unknownTenant_isNotAllowed() {
        when(tenantRepository.findByTenantKey("nobody")).thenReturn(Optional.empty());

        MockHttpServletRequest request = request("nobody");

        assertThatThrownBy(() -> resolver.resolve(request)).isInstanceOf(TenantNotAllowedException.class);
    }

    @Test
    void inactiveTenant_isNotAllowed() {
        when(tenantRepository.findByTenantKey("acme")).thenReturn(Optional.of(new Tenant(TENANT_ID, "acme", "SUSPENDED")));

        MockHttpServletRequest request = request("acme");

        assertThatThrownBy(() -> resolver.resolve(request)).isInstanceOf(TenantNotAllowedException.class);
    }
}
