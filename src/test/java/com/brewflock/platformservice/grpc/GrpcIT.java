package com.brewflock.platformservice.grpc;

import com.brewflock.contracts.identity.v1.GetMeRequest;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import com.brewflock.contracts.organization.v1.*;
import com.brewflock.contracts.tenancy.v1.*;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.BindableService;
import io.grpc.CallOptions;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The gRPC adapters over a real connection, on platform-db's schema, held against what REST does. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GrpcIT {

    private final HttpClient http = HttpClient.newHttpClient();
    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int restPort;

    @LocalGrpcServerPort
    private int grpcPort;

    @Autowired
    private List<BindableService> services;

    private ManagedChannel channel;
    private Person owner;
    private String tenant;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
        // Cached contexts stay alive: their workers would take the chat tests' work on the shared database
        registry.add("app.chat.workers-enabled", () -> "false");
    }

    private record Person(String token, String userId) {
    }

    @BeforeEach
    void aTenantWithItsOwner() {
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcPort).usePlaintext().build();
        owner = person();
        tenant = tenantOwnedBy(owner);
    }

    @AfterEach
    void close() {
        channel.shutdownNow();
    }

    @Test
    void getMeAnswersWhatRestAnswers() {
        String token = TestIssuer.token("grpc-first-" + UUID.randomUUID());

        // gRPC first: it provisions the user, REST then finds the same one
        var me = identity(token).getMe(GetMeRequest.getDefaultInstance());
        var rest = rest("GET", "/api/v1/me", token, null, null);

        assertThat(me.getUserId()).isEqualTo(rest.get("userId"));
        assertThat(me.getDisplayName()).isEqualTo(rest.get("displayName"));
        assertThat(me.hasEmail()).isFalse();
        assertThat(me.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void refusesACallWithoutAValidAccessToken() {
        var anonymous = IdentityServiceGrpc.newBlockingStub(channel);

        refused(Status.Code.UNAUTHENTICATED, () -> anonymous.getMe(GetMeRequest.getDefaultInstance()));
        refused(Status.Code.UNAUTHENTICATED,
                () -> identity("not-a-token").getMe(GetMeRequest.getDefaultInstance()));
        // Signed by the issuer and for this audience, but not an access token
        refused(Status.Code.UNAUTHENTICATED, () -> identity(TestIssuer.token("ID", "id-token", new String[0]))
                .getMe(GetMeRequest.getDefaultInstance()));
    }

    @Test
    void refusesAMessageOverTheLimit() {
        var huge = CreateOrganizationRequest.newBuilder().setName("x".repeat(70_000)).build();

        refused(Status.Code.RESOURCE_EXHAUSTED, () -> organizations(owner.token(), tenant).createOrganization(huge));
    }

    @Test
    void acceptsAsMuchMetadataAsRestAcceptsHeaders() {
        var padding = new io.grpc.Metadata();
        padding.put(io.grpc.Metadata.Key.of("x-padding", io.grpc.Metadata.ASCII_STRING_MARSHALLER), "x".repeat(9_000));
        var stub = identity(owner.token()).withInterceptors(
                io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(padding));

        assertThat(stub.getMe(GetMeRequest.getDefaultInstance()).getUserId()).isEqualTo(owner.userId());
    }

    @Test
    void healthNeedsNoToken() {
        var health = HealthGrpc.newBlockingStub(channel).check(HealthCheckRequest.getDefaultInstance());

        assertThat(health.getStatus().name()).isEqualTo("SERVING");
    }

    @Test
    void createIsIdempotentVisibleOverRestAndAudited() {
        var request = CreateOrganizationRequest.newBuilder()
                .setIdempotencyKey("key-" + UUID.randomUUID()).setName("Over gRPC").build();

        var first = organizations(owner.token(), tenant).createOrganization(request);
        var again = organizations(owner.token(), tenant).createOrganization(request);
        String id = first.getOrganization().getId();

        assertThat(first.getCreated()).isTrue();
        assertThat(again.getCreated()).isFalse();
        assertThat(again.getOrganization()).isEqualTo(first.getOrganization());
        assertThat(rest("GET", "/api/v1/organizations/" + id, owner.token(), tenant, null).get("name"))
                .isEqualTo("Over gRPC");
        assertThat(organizations(owner.token(), tenant).getOrganization(GetOrganizationRequest.newBuilder()
                .setOrganizationId(id).build()).getOrganization()).isEqualTo(first.getOrganization());
        assertThat(organizations(owner.token(), tenant)
                .listOrganizations(ListOrganizationsRequest.getDefaultInstance()).getTotal()).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.tenant_audit_event "
                + "WHERE tenant_id = ?::uuid AND action = 'organization.created'", Integer.class, tenant))
                .isEqualTo(1);
        // The key was used for another request
        refused(Status.Code.FAILED_PRECONDITION, () -> organizations(owner.token(), tenant)
                .createOrganization(request.toBuilder().setName("Else").build()));
    }

    @Test
    void refusesWhatRestRefusesAndWritesNothing() {
        var good = CreateOrganizationRequest.newBuilder().setIdempotencyKey("key-" + UUID.randomUUID()).setName("N");
        var stub = organizations(owner.token(), tenant);

        refused(Status.Code.INVALID_ARGUMENT, () -> stub.createOrganization(good.clone().setName("  ").build()));
        refused(Status.Code.INVALID_ARGUMENT,
                () -> stub.createOrganization(good.clone().setName("x".repeat(201)).build()));
        refused(Status.Code.INVALID_ARGUMENT,
                () -> stub.createOrganization(good.clone().setIdempotencyKey("short").build()));
        refused(Status.Code.INVALID_ARGUMENT, () -> stub.listOrganizations(
                ListOrganizationsRequest.newBuilder().setSize(101).build()));
        refused(Status.Code.INVALID_ARGUMENT, () -> stub.listOrganizations(
                ListOrganizationsRequest.newBuilder().setPage(-1).build()));
        refused(Status.Code.INVALID_ARGUMENT, () -> stub.getOrganization(
                GetOrganizationRequest.newBuilder().setOrganizationId("1-1-1-1-1").build()));
        refused(Status.Code.NOT_FOUND, () -> stub.getOrganization(
                GetOrganizationRequest.newBuilder().setOrganizationId(UUID.randomUUID().toString()).build()));
        assertThat(stub.listOrganizations(ListOrganizationsRequest.getDefaultInstance()).getTotal()).isZero();
    }

    @Test
    void refusesAnotherTenantAndAMissingOne() {
        Person stranger = person();
        String theirs = tenantOwnedBy(stranger);
        String id = organizations(owner.token(), tenant).createOrganization(CreateOrganizationRequest.newBuilder()
                .setIdempotencyKey("key-" + UUID.randomUUID()).setName("Private").build()).getOrganization().getId();
        var get = GetOrganizationRequest.newBuilder().setOrganizationId(id).build();

        refused(Status.Code.NOT_FOUND, () -> organizations(stranger.token(), theirs).getOrganization(get));
        refused(Status.Code.PERMISSION_DENIED, () -> organizations(stranger.token(), tenant).getOrganization(get));
        refused(Status.Code.INVALID_ARGUMENT, () -> organizations(owner.token(), null).getOrganization(get));
        refused(Status.Code.INVALID_ARGUMENT, () -> organizations(owner.token(), "nonsense").getOrganization(get));
    }

    @Test
    void myTenantsAreMineAndTheRegistryIsForPlatformAdministrators() {
        var mine = TenancyServiceGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers(owner.token(), null)))
                .listMyTenants(ListMyTenantsRequest.getDefaultInstance());
        assertThat(mine.getItemsList()).singleElement().satisfies(item -> {
            assertThat(item.getTenantId()).isEqualTo(tenant);
            assertThat(item.getRole()).isEqualTo(TenantRole.TENANT_ROLE_OWNER);
        });

        // A tenant's owner is not a platform administrator
        refused(Status.Code.PERMISSION_DENIED,
                () -> registry(owner.token()).listTenants(ListTenantsRequest.getDefaultInstance()));
        var all = registry(TestIssuer.token("admin-" + UUID.randomUUID(), "platform-admin"))
                .listTenants(ListTenantsRequest.newBuilder().setSize(100).build());
        assertThat(all.getItemsList()).anySatisfy(item -> assertThat(item.getId()).isEqualTo(tenant));
    }

    /** Over every RPC, so that a new one cannot be left open or forgotten in GrpcSecurityConfig. */
    @Test
    void everyRpcNeedsATokenAndTheRegistryAnAdministrator() {
        var ours = services.stream().flatMap(service -> service.bindService().getMethods().stream())
                .map(method -> method.getMethodDescriptor())
                .filter(method -> method.getFullMethodName().startsWith("platform."))
                .toList();
        assertThat(ours).hasSize(76);

        for (var method : ours) {
            String name = method.getFullMethodName();
            assertThat(call(method, null)).as(name).isEqualTo(Status.Code.UNAUTHENTICATED);
            var asUser = call(method, owner.token());
            if (name.startsWith("platform.tenancy.v1.TenantRegistryService/")
                    || name.startsWith("platform.entitlement.v1.SubscriptionService/")
                    || name.equals("platform.identity.v1.IdentityService/SearchUsers")) {
                assertThat(asUser).as(name).isEqualTo(Status.Code.PERMISSION_DENIED);
            } else {
                // An empty request is answered or found invalid: either way the rule let it through
                assertThat(asUser).as(name).isIn(Status.Code.OK, Status.Code.INVALID_ARGUMENT, Status.Code.NOT_FOUND);
            }
        }
    }

    @Test
    void theRegistryCreatesAndMovesATenant() {
        var admins = registry(TestIssuer.token("admin-" + UUID.randomUUID(), "platform-admin"));
        var create = CreateTenantRequest.newBuilder().setIdempotencyKey("key-" + UUID.randomUUID())
                .setTenantKey("g-" + UUID.randomUUID().toString().substring(0, 20)).setName("Made")
                .setOwnerUserId(owner.userId()).build();

        var made = admins.createTenant(create);
        String id = made.getTenant().getId();
        assertThat(made.getCreated()).isTrue();
        assertThat(admins.createTenant(create).getCreated()).isFalse();
        refused(Status.Code.ALREADY_EXISTS, () -> admins.createTenant(
                create.toBuilder().setIdempotencyKey("key-" + UUID.randomUUID()).build()));
        refused(Status.Code.INVALID_ARGUMENT,
                () -> admins.createTenant(create.toBuilder().setTenantKey("Not A Key").build()));

        var of = GetTenantRequest.newBuilder().setTenantId(id).build();
        assertThat(admins.getTenant(of).getTenant()).isEqualTo(made.getTenant());
        assertThat(admins.renameTenant(RenameTenantRequest.newBuilder().setTenantId(id).setName("Renamed").build())
                .getTenant().getName()).isEqualTo("Renamed");
        assertThat(admins.suspendTenant(SuspendTenantRequest.newBuilder().setTenantId(id).build())
                .getTenant().getStatus()).isEqualTo(TenantStatus.TENANT_STATUS_SUSPENDED);
        refused(Status.Code.PERMISSION_DENIED, () -> current(owner.token(), id)
                .getCurrentTenant(GetCurrentTenantRequest.getDefaultInstance()));
        assertThat(admins.activateTenant(ActivateTenantRequest.newBuilder().setTenantId(id).build())
                .getTenant().getStatus()).isEqualTo(TenantStatus.TENANT_STATUS_ACTIVE);
        assertThat(admins.listTenantMemberships(ListTenantMembershipsRequest.newBuilder().setTenantId(id).build())
                .getItemsList()).singleElement()
                .satisfies(m -> assertThat(m.getRole()).isEqualTo(TenantRole.TENANT_ROLE_OWNER));
        assertThat(admins.listAuditEvents(ListAuditEventsRequest.newBuilder().setTenantId(id).build())
                .getItemsList()).extracting(AuditEvent::getAction).contains("tenant.created", "tenant.activated");
        refused(Status.Code.NOT_FOUND, () -> admins.getTenant(
                GetTenantRequest.newBuilder().setTenantId(UUID.randomUUID().toString()).build()));
    }

    @Test
    void theSelectedTenantAndItsMembers() {
        var mine = current(owner.token(), tenant);
        Person friend = person();
        var add = AddMembershipRequest.newBuilder().setUserId(friend.userId())
                .setRole(TenantRole.TENANT_ROLE_MEMBER).build();

        assertThat(mine.getCurrentTenant(GetCurrentTenantRequest.getDefaultInstance()).getTenant().getId())
                .isEqualTo(tenant);
        assertThat(mine.renameCurrentTenant(RenameCurrentTenantRequest.newBuilder().setName("Mine").build())
                .getTenant().getName()).isEqualTo("Mine");
        refused(Status.Code.INVALID_ARGUMENT,
                () -> mine.addMembership(add.toBuilder().clearRole().build()));
        refused(Status.Code.INVALID_ARGUMENT,
                () -> mine.lookupUser(LookupUserRequest.getDefaultInstance()));
        refused(Status.Code.NOT_FOUND,
                () -> mine.lookupUser(LookupUserRequest.newBuilder().setEmail("nobody@example.test").build()));

        String membership = mine.addMembership(add).getMembership().getId();
        var asFriend = current(friend.token(), tenant);
        refused(Status.Code.PERMISSION_DENIED, () -> asFriend.renameCurrentTenant(
                RenameCurrentTenantRequest.newBuilder().setName("No").build()));
        assertThat(mine.listMemberships(ListMembershipsRequest.getDefaultInstance()).getTotal()).isEqualTo(2);
        assertThat(mine.changeMembershipRole(ChangeMembershipRoleRequest.newBuilder().setMembershipId(membership)
                .setRole(TenantRole.TENANT_ROLE_ADMIN).build()).getMembership().getRole())
                .isEqualTo(TenantRole.TENANT_ROLE_ADMIN);
        var revoked = mine.revokeMembership(RevokeMembershipRequest.newBuilder().setMembershipId(membership).build())
                .getMembership();
        assertThat(revoked.getStatus()).isEqualTo(MembershipStatus.MEMBERSHIP_STATUS_REVOKED);
        assertThat(revoked.hasRevokeTime()).isTrue();
        refused(Status.Code.PERMISSION_DENIED,
                () -> asFriend.getCurrentTenant(GetCurrentTenantRequest.getDefaultInstance()));
    }

    @Test
    void organizationsAndWorkspacesOverTheirWholeLife() {
        var organizations = organizations(owner.token(), tenant);
        var workspaces = workspaces(owner.token(), tenant);
        String organization = organizations.createOrganization(CreateOrganizationRequest.newBuilder()
                .setIdempotencyKey("key-" + UUID.randomUUID()).setName("Org").build()).getOrganization().getId();
        assertThat(organizations.renameOrganization(RenameOrganizationRequest.newBuilder()
                .setOrganizationId(organization).setName("Org 2").build()).getOrganization().getName())
                .isEqualTo("Org 2");

        var create = CreateWorkspaceRequest.newBuilder().setOrganizationId(organization)
                .setIdempotencyKey("key-" + UUID.randomUUID()).setName("Desk").build();
        String workspace = organizations.createWorkspace(create).getWorkspace().getId();
        assertThat(organizations.createWorkspace(create).getCreated()).isFalse();
        assertThat(organizations.listWorkspaces(ListWorkspacesRequest.newBuilder()
                .setOrganizationId(organization).build()).getTotal()).isEqualTo(1);

        Person agent = person();
        current(owner.token(), tenant).addMembership(AddMembershipRequest.newBuilder()
                .setUserId(agent.userId()).setRole(TenantRole.TENANT_ROLE_MEMBER).build());
        var inOrganization = organizations.addOrganizationMembership(AddOrganizationMembershipRequest.newBuilder()
                .setOrganizationId(organization).setUserId(agent.userId()).setRole(UnitRole.UNIT_ROLE_MEMBER)
                .build()).getMembership();
        var inWorkspace = workspaces.addWorkspaceMembership(AddWorkspaceMembershipRequest.newBuilder()
                .setWorkspaceId(workspace).setUserId(agent.userId()).setRole(UnitRole.UNIT_ROLE_MEMBER)
                .build()).getMembership();
        var enter = EnterWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build();
        assertThat(workspaces(agent.token(), tenant).enterWorkspace(enter).getUserId()).isEqualTo(agent.userId());
        assertThat(workspaces(agent.token(), tenant)
                .listMyWorkspaces(ListMyWorkspacesRequest.getDefaultInstance()).getTotal()).isEqualTo(1);
        refused(Status.Code.PERMISSION_DENIED, () -> workspaces(agent.token(), tenant).archiveWorkspace(
                ArchiveWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build()));
        assertThat(organizations.listOrganizationMemberships(ListOrganizationMembershipsRequest.newBuilder()
                .setOrganizationId(organization).build()).getItemsList())
                .extracting(Member::getId).contains(inOrganization.getId());
        assertThat(workspaces.changeWorkspaceMembershipRole(ChangeWorkspaceMembershipRoleRequest.newBuilder()
                .setWorkspaceId(workspace).setMembershipId(inWorkspace.getId()).setRole(UnitRole.UNIT_ROLE_ADMIN)
                .build()).getMembership().getRole()).isEqualTo(UnitRole.UNIT_ROLE_ADMIN);
        assertThat(organizations.changeOrganizationMembershipRole(ChangeOrganizationMembershipRoleRequest
                .newBuilder().setOrganizationId(organization).setMembershipId(inOrganization.getId())
                .setRole(UnitRole.UNIT_ROLE_ADMIN).build()).getMembership().getRole())
                .isEqualTo(UnitRole.UNIT_ROLE_ADMIN);
        assertThat(workspaces.listWorkspaceMemberships(ListWorkspaceMembershipsRequest.newBuilder()
                .setWorkspaceId(workspace).build()).getItemsList())
                .extracting(Member::getId).contains(inWorkspace.getId());
        assertThat(workspaces.revokeWorkspaceMembership(RevokeWorkspaceMembershipRequest.newBuilder()
                .setWorkspaceId(workspace).setMembershipId(inWorkspace.getId()).build()).getMembership().getStatus())
                .isEqualTo(MemberStatus.MEMBER_STATUS_REVOKED);
        assertThat(organizations.revokeOrganizationMembership(RevokeOrganizationMembershipRequest.newBuilder()
                .setOrganizationId(organization).setMembershipId(inOrganization.getId()).build())
                .getMembership().getStatus()).isEqualTo(MemberStatus.MEMBER_STATUS_REVOKED);
        refused(Status.Code.PERMISSION_DENIED, () -> workspaces(agent.token(), tenant).enterWorkspace(enter));

        var one = GetWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build();
        assertThat(workspaces.renameWorkspace(RenameWorkspaceRequest.newBuilder().setWorkspaceId(workspace)
                .setName("Desk 2").build()).getWorkspace().getName()).isEqualTo("Desk 2");
        workspaces.suspendWorkspace(SuspendWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build());
        assertThat(workspaces.getWorkspace(one).getWorkspace().getStatus())
                .isEqualTo(WorkspaceStatus.WORKSPACE_STATUS_SUSPENDED);
        workspaces.activateWorkspace(ActivateWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build());
        workspaces.archiveWorkspace(ArchiveWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build());
        refused(Status.Code.FAILED_PRECONDITION, () -> workspaces.activateWorkspace(
                ActivateWorkspaceRequest.newBuilder().setWorkspaceId(workspace).build()));
        organizations.suspendOrganization(
                SuspendOrganizationRequest.newBuilder().setOrganizationId(organization).build());
        organizations.activateOrganization(
                ActivateOrganizationRequest.newBuilder().setOrganizationId(organization).build());
        assertThat(organizations.archiveOrganization(
                ArchiveOrganizationRequest.newBuilder().setOrganizationId(organization).build())
                .getOrganization().getStatus()).isEqualTo(OrganizationStatus.ORGANIZATION_STATUS_ARCHIVED);
    }

    // ---- helpers ----

    private static void refused(Status.Code code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(StatusRuntimeException.class,
                e -> assertThat(e.getStatus().getCode()).as(e.getStatus().toString()).isEqualTo(code));
    }

    private static Metadata headers(String token, String tenantId) {
        var headers = new Metadata();
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        if (tenantId != null) {
            headers.put(Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER), tenantId);
        }
        return headers;
    }

    private static <S extends AbstractStub<S>> S as(S stub, String token, String tenantId) {
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers(token, tenantId)));
    }

    private IdentityServiceGrpc.IdentityServiceBlockingStub identity(String token) {
        return as(IdentityServiceGrpc.newBlockingStub(channel), token, null);
    }

    private OrganizationServiceGrpc.OrganizationServiceBlockingStub organizations(String token, String tenantId) {
        return as(OrganizationServiceGrpc.newBlockingStub(channel), token, tenantId);
    }

    private TenantRegistryServiceGrpc.TenantRegistryServiceBlockingStub registry(String token) {
        return as(TenantRegistryServiceGrpc.newBlockingStub(channel), token, null);
    }

    private Status.Code call(MethodDescriptor<?, ?> method, String token) {
        @SuppressWarnings("unchecked")
        var typed = (MethodDescriptor<Object, Object>) method;
        var empty = typed.parseRequest(java.io.InputStream.nullInputStream());
        var through = token == null ? channel : io.grpc.ClientInterceptors.intercept(channel,
                MetadataUtils.newAttachHeadersInterceptor(headers(token, tenant)));
        try {
            ClientCalls.blockingUnaryCall(through, typed, CallOptions.DEFAULT, empty);
            return Status.Code.OK;
        } catch (StatusRuntimeException e) {
            return e.getStatus().getCode();
        }
    }

    private CurrentTenantServiceGrpc.CurrentTenantServiceBlockingStub current(String token, String tenantId) {
        return as(CurrentTenantServiceGrpc.newBlockingStub(channel), token, tenantId);
    }

    private WorkspaceServiceGrpc.WorkspaceServiceBlockingStub workspaces(String token, String tenantId) {
        return as(WorkspaceServiceGrpc.newBlockingStub(channel), token, tenantId);
    }

    private Person person() {
        String token = TestIssuer.token("person-" + UUID.randomUUID());
        return new Person(token, (String) rest("GET", "/api/v1/me", token, null, null).get("userId"));
    }

    private String tenantOwnedBy(Person person) {
        String body = "{\"tenantKey\":\"t-" + UUID.randomUUID().toString().substring(0, 20)
                + "\",\"name\":\"T\",\"ownerUserId\":\"" + person.userId() + "\"}";
        return (String) rest("POST", "/api/v1/tenants",
                TestIssuer.token("admin-" + UUID.randomUUID(), "platform-admin"), null, body).get("id");
    }

    private Map<String, Object> rest(String method, String path, String token, String tenantId, String body) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + restPort + path))
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json").header("Idempotency-Key", "key-" + UUID.randomUUID());
        }
        if (tenantId != null) {
            request.header("X-Tenant-ID", tenantId);
        }
        var response = http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).join();
        assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
        return JsonParserFactory.getJsonParser().parseMap(response.body());
    }
}
