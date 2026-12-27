package com.brewflock.platformservice.entitlement.internal;

import com.brewflock.contracts.entitlement.v1.GetSubscriptionRequest;
import com.brewflock.contracts.entitlement.v1.GetSubscriptionResponse;
import com.brewflock.contracts.entitlement.v1.SetSubscriptionRequest;
import com.brewflock.contracts.entitlement.v1.SetSubscriptionResponse;
import com.brewflock.contracts.entitlement.v1.Subscription;
import com.brewflock.contracts.entitlement.v1.SubscriptionPlan;
import com.brewflock.contracts.entitlement.v1.SubscriptionServiceGrpc;
import com.brewflock.contracts.entitlement.v1.SubscriptionStatus;
import com.brewflock.platformservice.entitlement.Entitlements;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.identity.IdentityFacade;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** {@link SubscriptionController} over gRPC. */
@Service
@RegisterReflectionForBinding(SubscriptionController.SubscriptionRequest.class)
class SubscriptionGrpcService extends SubscriptionServiceGrpc.SubscriptionServiceImplBase {

    private final SubscriptionService subscriptions;
    private final IdentityFacade identity;
    private final GrpcRequests requests;

    SubscriptionGrpcService(SubscriptionService subscriptions, IdentityFacade identity, GrpcRequests requests) {
        this.subscriptions = subscriptions;
        this.identity = identity;
        this.requests = requests;
    }

    @Override
    public void getSubscription(GetSubscriptionRequest request, StreamObserver<GetSubscriptionResponse> observer) {
        var tenantId = requests.id("tenant_id", request.getTenantId());
        identity.resolve(requests.token());
        GrpcRequests.reply(observer, GetSubscriptionResponse.newBuilder()
                .setSubscription(subscription(subscriptions.get(tenantId))).build());
    }

    @Override
    public void setSubscription(SetSubscriptionRequest request, StreamObserver<SetSubscriptionResponse> observer) {
        var tenantId = requests.id("tenant_id", request.getTenantId());
        var body = requests.valid(new SubscriptionController.SubscriptionRequest(
                plan(request.getPlan()), status(request.getStatus())));
        var set = subscriptions.set(identity.resolve(requests.token()).userId(), tenantId, body.plan(), body.status());
        GrpcRequests.reply(observer, SetSubscriptionResponse.newBuilder().setSubscription(subscription(set)).build());
    }

    // UNSPECIFIED is null, for the record's @NotNull to refuse
    private static SubscriptionService.Plan plan(SubscriptionPlan plan) {
        return switch (plan) {
            case SUBSCRIPTION_PLAN_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "plan is not known");
            default -> SubscriptionService.Plan.valueOf(plan.name().substring("SUBSCRIPTION_PLAN_".length()));
        };
    }

    private static SubscriptionService.Status status(SubscriptionStatus status) {
        return switch (status) {
            case SUBSCRIPTION_STATUS_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "status is not known");
            default -> SubscriptionService.Status.valueOf(status.name().substring("SUBSCRIPTION_STATUS_".length()));
        };
    }

    private static Subscription subscription(Entitlements e) {
        var rest = SubscriptionController.SubscriptionResponse.of(e);
        return Subscription.newBuilder()
                .setPlan(SubscriptionPlan.valueOf("SUBSCRIPTION_PLAN_" + rest.plan()))
                .setStatus(SubscriptionStatus.valueOf("SUBSCRIPTION_STATUS_" + rest.status()))
                .setCurrent(rest.current())
                .addAllCapabilities(rest.capabilities())
                .build();
    }
}
