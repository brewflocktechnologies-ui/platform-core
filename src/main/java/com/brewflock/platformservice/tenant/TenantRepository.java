package com.brewflock.platformservice.tenant;

import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends Repository<Tenant, UUID> {
    Optional<Tenant> findByTenantKey(String tenantKey);
}
