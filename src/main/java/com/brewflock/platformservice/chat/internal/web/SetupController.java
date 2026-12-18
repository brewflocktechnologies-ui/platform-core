package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.setup.SetupService;
import com.brewflock.platformservice.chat.internal.setup.SetupService.Inbox;
import com.brewflock.platformservice.chat.internal.setup.SetupService.WidgetSite;
import com.brewflock.platformservice.chat.internal.web.Payloads.CreateInbox;
import com.brewflock.platformservice.chat.internal.web.Payloads.CreateSite;
import com.brewflock.platformservice.chat.internal.web.Payloads.Items;
import com.brewflock.platformservice.chat.internal.web.Payloads.NewWidgetConfig;
import com.brewflock.platformservice.chat.internal.web.Payloads.UpdateInbox;
import com.brewflock.platformservice.chat.internal.web.Payloads.UpdateSite;
import com.brewflock.platformservice.chat.internal.widget.WidgetConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Chat setup of a workspace (chat.configure). */
@RestController
@RequestMapping("/api/v1/chat/workspaces/{workspaceId}")
@SecurityRequirement(name = "bearer")
class SetupController {

    private static final String TENANT = "X-Tenant-ID";

    private final SetupService setup;
    private final WidgetConfigService widgetConfigs;

    SetupController(SetupService setup, WidgetConfigService widgetConfigs) {
        this.setup = setup;
        this.widgetConfigs = widgetConfigs;
    }

    @Operation(summary = "A widget site's saved settings (chat.configure)")
    @GetMapping("/widget-sites/{siteId}/config")
    WidgetConfigService.SavedConfig widgetConfig(@AuthenticationPrincipal Jwt token,
                                                 @RequestHeader(TENANT) UUID tenantId,
                                                 @PathVariable UUID workspaceId, @PathVariable UUID siteId) {
        return widgetConfigs.saved(token, tenantId, workspaceId, siteId);
    }

    @Operation(summary = "Replace a widget site's settings (chat.configure)")
    @PutMapping("/widget-sites/{siteId}/config")
    WidgetConfigService.SavedConfig saveWidgetConfig(@AuthenticationPrincipal Jwt token,
                                                     @RequestHeader(TENANT) UUID tenantId,
                                                     @PathVariable UUID workspaceId, @PathVariable UUID siteId,
                                                     @Valid @RequestBody NewWidgetConfig request) {
        return widgetConfigs.save(token, tenantId, workspaceId, siteId, request.checked());
    }

    @Operation(summary = "Create an inbox (chat.configure); repeating it changes nothing")
    @PostMapping("/inboxes")
    ResponseEntity<Inbox> createInbox(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                                      @PathVariable UUID workspaceId, @Valid @RequestBody CreateInbox request) {
        var result = setup.createInbox(token, tenantId, workspaceId, request.code(), request.name());
        return Payloads.createdOrReplayed(result.inbox(), result.created());
    }

    @PatchMapping("/inboxes/{inboxId}")
    Inbox updateInbox(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                      @PathVariable UUID workspaceId, @PathVariable UUID inboxId,
                      @Valid @RequestBody UpdateInbox request) {
        return setup.updateInbox(token, tenantId, workspaceId, inboxId, request.name(), request.status());
    }

    @Operation(summary = "The workspace's inboxes (chat.agent or chat.configure)")
    @GetMapping("/inboxes")
    Items<Inbox> inboxes(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                         @PathVariable UUID workspaceId) {
        return new Items<>(setup.inboxes(token, tenantId, workspaceId));
    }

    @PostMapping("/widget-sites")
    @ResponseStatus(HttpStatus.CREATED)
    WidgetSite createSite(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID workspaceId, @Valid @RequestBody CreateSite request) {
        return setup.createSite(token, tenantId, workspaceId, request.inboxId(), request.name(),
                request.allowedOrigins(), request.allowAnonymous());
    }

    @GetMapping("/widget-sites")
    Items<WidgetSite> sites(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                            @PathVariable UUID workspaceId) {
        return new Items<>(setup.sites(token, tenantId, workspaceId));
    }

    @PatchMapping("/widget-sites/{siteId}")
    WidgetSite updateSite(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                          @PathVariable UUID workspaceId, @PathVariable UUID siteId,
                          @Valid @RequestBody UpdateSite request) {
        return setup.updateSite(token, tenantId, workspaceId, siteId, request.name(), request.allowedOrigins(),
                request.allowAnonymous(), request.enabled());
    }
}
