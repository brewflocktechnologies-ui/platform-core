package com.brewflock.platformservice.tenancy.internal.domain;

import com.brewflock.platformservice.problem.DomainException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenancyRulesTest {

    @ParameterizedTest
    @CsvSource({"PROVISIONING,ACTIVE,true", "ACTIVE,SUSPENDED,true", "SUSPENDED,ACTIVE,true",
            "PROVISIONING,SUSPENDED,false", "ACTIVE,PROVISIONING,false", "ARCHIVED,ACTIVE,false", "DELETED,ACTIVE,false"})
    void aTenantFollowsItsLifecycle(TenantStatus from, TenantStatus to, boolean allowed) {
        assertThat(from.canBecome(to)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @CsvSource({"OWNER,ACTIVE,0,true", "OWNER,ACTIVE,1,false", "OWNER,REVOKED,0,false", "ADMIN,ACTIVE,0,false"})
    void theLastActiveOwnerStays(MemberRole role, MembershipStatus status, long owners, boolean refused) {
        var member = new Membership(UUID.randomUUID(), UUID.randomUUID(), role, status, Instant.now(), null);

        if (refused) {
            assertThatThrownBy(() -> member.requireAnotherOwner(owners)).isInstanceOf(DomainException.class);
        } else {
            assertThatCode(() -> member.requireAnotherOwner(owners)).doesNotThrowAnyException();
        }
    }

    @Test
    void rolesMapToTheReferenceData() {
        for (MemberRole role : MemberRole.values()) {
            assertThat(MemberRole.fromCode(role.code())).isEqualTo(role);
        }
    }
}
