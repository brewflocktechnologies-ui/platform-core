package com.brewflock.platformservice.tenant;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reads the tenant key from the X-Tenant-Key header and looks it up in platform.tenant.
 * The header is not authenticated: this is only safe while the service is reachable solely through
 * a trusted gateway. It is to be replaced by a token-based resolver.
 */
@Component
public class HeaderTenantResolver implements TenantResolver {
    public static final String HEADER = "X-Tenant-Key";

    private final TenantRepository tenantRepository;

    public HeaderTenantResolver(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Override
    public UUID resolve(HttpServletRequest request) {
        String key = request.getHeader(HEADER);
        if (key == null || key.isBlank()) {
            throw new TenantRequiredException("Missing " + HEADER + " header");
        }
        return tenantRepository.findByTenantKey(key.trim())
                .filter(Tenant::isActive)
                .map(Tenant::getId)
                .orElseThrow(() -> new TenantNotAllowedException("Unknown or inactive tenant"));
    }
}
