package com.brewflock.platformservice.grpc;

import com.brewflock.contracts.identity.v1.GetMeRequest;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import com.brewflock.contracts.organization.v1.CreateOrganizationRequest;
import com.brewflock.contracts.organization.v1.GetOrganizationRequest;
import com.brewflock.contracts.organization.v1.ListOrganizationsRequest;
import com.brewflock.contracts.organization.v1.OrganizationServiceGrpc;
import com.brewflock.contracts.tenancy.v1.ListMyTenantsRequest;
import com.brewflock.contracts.tenancy.v1.ListTenantsRequest;
import com.brewflock.contracts.tenancy.v1.TenancyServiceGrpc;
import com.brewflock.contracts.tenancy.v1.TenantRegistryServiceGrpc;
import com.brewflock.contracts.tenancy.v1.TenantRole;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

    private ManagedChannel channel;
    private Person owner;
    private String tenant;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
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
