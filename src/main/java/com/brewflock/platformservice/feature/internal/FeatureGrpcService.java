package com.brewflock.platformservice.feature.internal;

import com.brewflock.contracts.entitlement.v1.SubscriptionPlan;
import com.brewflock.contracts.entitlement.v1.SubscriptionStatus;
import com.brewflock.contracts.feature.v1.CapabilityAccess;
import com.brewflock.contracts.feature.v1.FeatureServiceGrpc;
import com.brewflock.contracts.feature.v1.GetMyCapabilitiesRequest;
import com.brewflock.contracts.feature.v1.GetMyCapabilitiesResponse;
import com.brewflock.contracts.feature.v1.GetSupportSettingsRequest;
import com.brewflock.contracts.feature.v1.GetSupportSettingsResponse;
import com.brewflock.contracts.feature.v1.SetSupportSettingsRequest;
import com.brewflock.contracts.feature.v1.SetSupportSettingsResponse;
import com.brewflock.contracts.feature.v1.SupportSetting;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** {@link FeatureController} over gRPC: the operations the web apps call. */
@Service
@RegisterReflectionForBinding(FeatureController.SupportSettingsRequest.class)
class FeatureGrpcService extends FeatureServiceGrpc.FeatureServiceImplBase {

    private final EffectiveFeatureAccess features;
    private final SupportSettings support;
    private final GrpcRequests requests;

    FeatureGrpcService(EffectiveFeatureAccess features, SupportSettings support, GrpcRequests requests) {
        this.features = features;
        this.support = support;
        this.requests = requests;
    }

    @Override
    public void getMyCapabilities(GetMyCapabilitiesRequest request,
                                  StreamObserver<GetMyCapabilitiesResponse> observer) {
        var mine = features.of(requests.token(), requests.tenant());
        var response = GetMyCapabilitiesResponse.newBuilder()
                .setPlan(SubscriptionPlan.valueOf("SUBSCRIPTION_PLAN_" + mine.plan()))
                .setSubscriptionStatus(
                        SubscriptionStatus.valueOf("SUBSCRIPTION_STATUS_" + mine.subscriptionStatus()));
        mine.capabilities().forEach(access -> response.addCapabilities(CapabilityAccess.newBuilder()
                .setCapability(access.capability())
                .setEntitled(access.entitled())
                .setRolledOut(access.rolledOut())
                .setAllowed(access.allowed())));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void getSupportSettings(GetSupportSettingsRequest request,
                                   StreamObserver<GetSupportSettingsResponse> observer) {
        var setting = support.get(requests.token(), requests.id("tenant_id", request.getTenantId()));
        GrpcRequests.reply(observer, GetSupportSettingsResponse.newBuilder().setSetting(setting(setting)).build());
    }

    @Override
    public void setSupportSettings(SetSupportSettingsRequest request,
                                   StreamObserver<SetSupportSettingsResponse> observer) {
        var tenantId = requests.id("tenant_id", request.getTenantId());
        var body = requests.valid(new FeatureController.SupportSettingsRequest(mode(request.getMode())));
        var setting = support.set(requests.token(), tenantId, body.mode());
        GrpcRequests.reply(observer, SetSupportSettingsResponse.newBuilder().setSetting(setting(setting)).build());
    }

    // UNSPECIFIED is null, for the record's @NotNull to refuse
    private static SupportMode mode(com.brewflock.contracts.feature.v1.SupportMode mode) {
        return switch (mode) {
            case SUPPORT_MODE_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "mode is not known");
            default -> SupportMode.valueOf(mode.name().substring("SUPPORT_MODE_".length()));
        };
    }

    private static SupportSetting setting(SupportSettings.Setting setting) {
        return SupportSetting.newBuilder()
                .setMode(com.brewflock.contracts.feature.v1.SupportMode.valueOf(
                        "SUPPORT_MODE_" + setting.mode().name()))
                .setUsable(setting.usable())
                .addAllMissing(setting.missing())
                .build();
    }
}
