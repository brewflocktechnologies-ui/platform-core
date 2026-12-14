package com.brewflock.platformservice.organization.internal;

/** The two membership tables have the same shape. The names are constants: they are safe inside SQL. */
enum Level {
    ORGANIZATION("platform.organization_membership", "organization_id", "ORG_", "organization_membership"),
    WORKSPACE("platform.workspace_membership", "workspace_id", "WORKSPACE_", "workspace_membership");

    final String table;
    final String parentColumn;
    private final String rolePrefix;
    final String resourceType;

    Level(String table, String parentColumn, String rolePrefix, String resourceType) {
        this.table = table;
        this.parentColumn = parentColumn;
        this.rolePrefix = rolePrefix;
        this.resourceType = resourceType;
    }

    String code(Role role) {
        return rolePrefix + role.name();
    }

    Role role(String code) {
        return Role.valueOf(code.substring(rolePrefix.length()));
    }
}
