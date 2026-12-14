package com.brewflock.platformservice.tenancy.internal.domain;

/** The tenant-level roles. What each may do is data: platform.role_permission. */
public enum MemberRole {
    OWNER, ADMIN, MEMBER;

    public String code() {
        return "TENANT_" + name();
    }

    public static MemberRole fromCode(String code) {
        return valueOf(code.substring("TENANT_".length()));
    }
}
