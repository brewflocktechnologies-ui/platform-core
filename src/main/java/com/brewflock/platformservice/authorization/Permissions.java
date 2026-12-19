package com.brewflock.platformservice.authorization;

/** The permission codes of platform.permission that the application checks. */
public final class Permissions {

    public static final String TENANT_READ = "tenant.read";
    public static final String TENANT_MANAGE = "tenant.manage";
    public static final String MEMBER_MANAGE = "member.manage";
    public static final String ORGANIZATION_READ = "organization.read";
    public static final String ORGANIZATION_MANAGE = "organization.manage";
    public static final String WORKSPACE_READ = "workspace.read";
    public static final String WORKSPACE_MANAGE = "workspace.manage";
    public static final String WORKSPACE_MEMBERS = "workspace.member.manage";

    public static final String SUPPORT_MANAGE = "support.manage";

    public static final String DESIGN_MANAGE = "design.manage";

    public static final String CHAT_CONFIGURE = "chat.configure";
    public static final String CHAT_AGENT = "chat.agent";
    public static final String CHAT_SUPERVISE = "chat.supervise";

    private Permissions() {
    }
}
