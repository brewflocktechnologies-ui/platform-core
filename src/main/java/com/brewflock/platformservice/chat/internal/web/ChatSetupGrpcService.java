package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.contracts.chat.v1.ChatSetupServiceGrpc;
import com.brewflock.contracts.chat.v1.CreateInboxRequest;
import com.brewflock.contracts.chat.v1.CreateInboxResponse;
import com.brewflock.contracts.chat.v1.CreateWidgetSiteRequest;
import com.brewflock.contracts.chat.v1.CreateWidgetSiteResponse;
import com.brewflock.contracts.chat.v1.ListInboxesRequest;
import com.brewflock.contracts.chat.v1.ListInboxesResponse;
import com.brewflock.contracts.chat.v1.ListWidgetSitesRequest;
import com.brewflock.contracts.chat.v1.ListWidgetSitesResponse;
import com.brewflock.contracts.chat.v1.UpdateInboxRequest;
import com.brewflock.contracts.chat.v1.UpdateInboxResponse;
import com.brewflock.contracts.chat.v1.UpdateWidgetSiteRequest;
import com.brewflock.contracts.chat.v1.UpdateWidgetSiteResponse;
import com.brewflock.platformservice.chat.internal.setup.SetupService;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.stub.StreamObserver;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;

/** SetupController over gRPC, with the same constraints. */
@Service
// The native binary checks nothing on a validated record it has no hint for
@RegisterReflectionForBinding({Payloads.CreateInbox.class,
        Payloads.UpdateInbox.class,
        Payloads.CreateSite.class,
        Payloads.UpdateSite.class})
class ChatSetupGrpcService extends ChatSetupServiceGrpc.ChatSetupServiceImplBase {

    private final SetupService setup;
    private final GrpcRequests requests;

    ChatSetupGrpcService(SetupService setup, GrpcRequests requests) {
        this.setup = setup;
        this.requests = requests;
    }

    @Override
    public void createInbox(CreateInboxRequest request, StreamObserver<CreateInboxResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var body = requests.valid(new Payloads.CreateInbox(request.getCode(), request.getName()));
        var result = setup.createInbox(requests.token(), requests.tenant(), workspaceId, body.code(), body.name());
        GrpcRequests.reply(observer, CreateInboxResponse.newBuilder()
                .setInbox(ChatProto.inbox(result.inbox())).setCreated(result.created()).build());
    }

    @Override
    public void updateInbox(UpdateInboxRequest request, StreamObserver<UpdateInboxResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var inboxId = requests.id("inbox_id", request.getInboxId());
        var body = requests.valid(new Payloads.UpdateInbox(
                request.hasName() ? request.getName() : null,
                request.hasStatus() ? ChatProto.text(request.getStatus(), "INBOX_STATUS_") : null));
        var inbox = setup.updateInbox(requests.token(), requests.tenant(), workspaceId, inboxId, body.name(), body.status());
        GrpcRequests.reply(observer, UpdateInboxResponse.newBuilder().setInbox(ChatProto.inbox(inbox)).build());
    }

    @Override
    public void listInboxes(ListInboxesRequest request, StreamObserver<ListInboxesResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var response = ListInboxesResponse.newBuilder();
        setup.inboxes(requests.token(), requests.tenant(), workspaceId).forEach(item -> response.addItems(ChatProto.inbox(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void createWidgetSite(CreateWidgetSiteRequest request, StreamObserver<CreateWidgetSiteResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var body = requests.valid(new Payloads.CreateSite(requests.id("inbox_id", request.getInboxId()),
                request.getName(), request.getAllowedOriginsList(),
                request.hasAllowAnonymous() ? request.getAllowAnonymous() : null));
        var site = setup.createSite(requests.token(), requests.tenant(), workspaceId, body.inboxId(), body.name(),
                body.allowedOrigins(), body.allowAnonymous());
        GrpcRequests.reply(observer, CreateWidgetSiteResponse.newBuilder().setWidgetSite(ChatProto.widgetSite(site)).build());
    }

    @Override
    public void listWidgetSites(ListWidgetSitesRequest request, StreamObserver<ListWidgetSitesResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var response = ListWidgetSitesResponse.newBuilder();
        setup.sites(requests.token(), requests.tenant(), workspaceId).forEach(item -> response.addItems(ChatProto.widgetSite(item)));
        GrpcRequests.reply(observer, response.build());
    }

    @Override
    public void updateWidgetSite(UpdateWidgetSiteRequest request, StreamObserver<UpdateWidgetSiteResponse> observer) {
        var workspaceId = requests.id("workspace_id", request.getWorkspaceId());
        var siteId = requests.id("site_id", request.getSiteId());
        var body = requests.valid(new Payloads.UpdateSite(
                request.hasName() ? request.getName() : null,
                request.hasAllowedOrigins() ? request.getAllowedOrigins().getOriginsList() : null,
                request.hasAllowAnonymous() ? request.getAllowAnonymous() : null,
                request.hasEnabled() ? request.getEnabled() : null));
        var site = setup.updateSite(requests.token(), requests.tenant(), workspaceId, siteId, body.name(),
                body.allowedOrigins(), body.allowAnonymous(), body.enabled());
        GrpcRequests.reply(observer, UpdateWidgetSiteResponse.newBuilder().setWidgetSite(ChatProto.widgetSite(site)).build());
    }
}
