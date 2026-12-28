package com.brewflock.platformservice.grpc;

import com.brewflock.contracts.entitlement.v1.*;
import com.brewflock.contracts.feature.v1.*;
import com.brewflock.contracts.identity.v1.IdentityServiceGrpc;
import com.brewflock.contracts.identity.v1.SearchUsersRequest;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Subscription, features and user search over gRPC, held against REST. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GrpcPlatformIT extends GrpcParity {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
        // Cached contexts stay alive: their workers would take the chat tests' work on the shared database
        registry.add("app.chat.workers-enabled", () -> "false");
    }

    @Test
    void subscriptionsAnswerWhatRestAnswers() {
        String path = "/api/v1/tenants/" + tenant + "/subscription";
        var get = GetSubscriptionRequest.newBuilder().setTenantId(tenant).build();
        same(subscriptions().getSubscription(get).getSubscription(), rest("GET", path, platformAdmin, null, null));

        var set = SetSubscriptionRequest.newBuilder().setTenantId(tenant)
                .setPlan(SubscriptionPlan.SUBSCRIPTION_PLAN_PROFESSIONAL)
                .setStatus(SubscriptionStatus.SUBSCRIPTION_STATUS_ACTIVE).build();
        var changed = subscriptions().setSubscription(set).getSubscription();
        assertThat(changed.getPlan()).isEqualTo(SubscriptionPlan.SUBSCRIPTION_PLAN_PROFESSIONAL);
        same(changed, rest("GET", path, platformAdmin, null, null));

        invalid(() -> subscriptions().setSubscription(set.toBuilder().clearPlan().build()));
        invalid(() -> subscriptions().setSubscription(set.toBuilder().clearStatus().build()));
        invalid(() -> subscriptions().setSubscription(set.toBuilder().setPlanValue(99).build()));
        invalid(() -> subscriptions().getSubscription(GetSubscriptionRequest.getDefaultInstance()));
        String nobody = UUID.randomUUID().toString();
        refusedAs("NOT_FOUND", rest("GET", "/api/v1/tenants/" + nobody + "/subscription", platformAdmin, null, null),
                () -> subscriptions().getSubscription(get.toBuilder().setTenantId(nobody).build()));
        refused(io.grpc.Status.Code.PERMISSION_DENIED, () -> as(SubscriptionServiceGrpc.newBlockingStub(channel),
                owner, null).getSubscription(get));
    }

    @Test
    void featuresAnswerWhatRestAnswers() {
        var request = GetMyCapabilitiesRequest.getDefaultInstance();
        same(features(owner, tenant).getMyCapabilities(request),
                rest("GET", "/api/v1/me/capabilities", owner, tenant, null));

        String path = "/api/v1/tenants/" + tenant + "/support-settings";
        var get = GetSupportSettingsRequest.newBuilder().setTenantId(tenant).build();
        same(features(owner, null).getSupportSettings(get).getSetting(), rest("GET", path, owner, null, null));

        var set = SetSupportSettingsRequest.newBuilder().setTenantId(tenant)
                .setMode(SupportMode.SUPPORT_MODE_AI_FIRST).build();
        // Starter does not include AI
        refusedAs("UNPROCESSABLE", rest("PATCH", path, owner, null, "{\"mode\":\"AI_FIRST\"}"),
                () -> features(owner, null).setSupportSettings(set));
        assertThat(rest("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}").status()).isEqualTo(200);
        var changed = features(owner, null).setSupportSettings(set).getSetting();
        assertThat(changed.getMode()).isEqualTo(SupportMode.SUPPORT_MODE_AI_FIRST);
        same(changed, rest("GET", path, owner, null, null));
        assertThat(rest("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"STARTER\",\"status\":\"ACTIVE\"}").status()).isEqualTo(200);
        var downgraded = features(owner, null).getSupportSettings(get).getSetting();
        assertThat(downgraded.getMissingList()).isNotEmpty();
        same(downgraded, rest("GET", path, owner, null, null));

        invalid(() -> features(owner, null).setSupportSettings(set.toBuilder().clearMode().build()));
        invalid(() -> features(owner, null).setSupportSettings(set.toBuilder().setModeValue(99).build()));
        invalid(() -> features(owner, null).getMyCapabilities(request));
        invalid(() -> features(owner, null).getSupportSettings(GetSupportSettingsRequest.getDefaultInstance()));

        Person member = api.person();
        assertThat(rest("POST", "/api/v1/memberships", owner, tenant,
                "{\"userId\":\"" + member.userId() + "\",\"role\":\"MEMBER\"}").status()).isEqualTo(200);
        refusedAs("DENIED", rest("PATCH", path, member, null, "{\"mode\":\"HUMAN_ONLY\"}"),
                () -> features(member, null).setSupportSettings(
                        set.toBuilder().setMode(SupportMode.SUPPORT_MODE_HUMAN_ONLY).build()));

        Person stranger = api.person();
        api.tenantOwnedBy(platformAdmin, stranger);
        refusedAs("DENIED", rest("GET", "/api/v1/me/capabilities", stranger, tenant, null),
                () -> features(stranger, tenant).getMyCapabilities(request));
        refusedAs("DENIED", rest("GET", path, stranger, null, null),
                () -> features(stranger, null).getSupportSettings(get));
    }

    @Test
    void userSearchAnswersWhatRestAnswers() {
        String mail = "grpc-" + UUID.randomUUID();
        admin.update("UPDATE platform.platform_user SET email = ? WHERE id = ?::uuid", mail + "@example.test",
                owner.userId());
        var users = as(IdentityServiceGrpc.newBlockingStub(channel), platformAdmin, null);

        var found = users.searchUsers(SearchUsersRequest.newBuilder().setQ(mail).build());

        assertThat(found.getItemsList()).singleElement()
                .satisfies(hit -> assertThat(hit.getId()).isEqualTo(owner.userId()));
        same(found, rest("GET", "/api/v1/platform/users?q=" + mail, platformAdmin, null, null));
        invalid(() -> users.searchUsers(SearchUsersRequest.newBuilder().setQ("a").build()));
        invalid(() -> users.searchUsers(SearchUsersRequest.newBuilder().setQ("   ").build()));
        invalid(() -> users.searchUsers(SearchUsersRequest.newBuilder().setQ("x".repeat(101)).build()));
    }

    private SubscriptionServiceGrpc.SubscriptionServiceBlockingStub subscriptions() {
        return as(SubscriptionServiceGrpc.newBlockingStub(channel), platformAdmin, null);
    }

    private FeatureServiceGrpc.FeatureServiceBlockingStub features(Person as, String tenantId) {
        return as(FeatureServiceGrpc.newBlockingStub(channel), as, tenantId);
    }
}
