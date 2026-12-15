package com.brewflock.platformservice.chat.internal.web;

import com.brewflock.platformservice.chat.internal.assignment.AssignmentService;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService.Assignment;
import com.brewflock.platformservice.chat.internal.assignment.AssignmentService.QueueEntry;
import com.brewflock.platformservice.chat.internal.web.Payloads.Items;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** A workspace's queues and what its agents take from them. */
@RestController
@RequestMapping("/api/v1/chat/workspaces/{workspaceId}")
@SecurityRequirement(name = "bearer")
class AssignmentController {

    private static final String TENANT = "X-Tenant-ID";

    private final AssignmentService assignments;

    AssignmentController(AssignmentService assignments) {
        this.assignments = assignments;
    }

    @Operation(summary = "Who is waiting, oldest first (an agent of the inbox, or chat.supervise)")
    @GetMapping("/inboxes/{inboxId}/queue")
    Items<QueueEntry> queue(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                            @PathVariable UUID workspaceId, @PathVariable UUID inboxId,
                            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return new Items<>(assignments.queue(token, tenantId, workspaceId, inboxId, limit));
    }

    @Operation(summary = "Take a waiting entry; repeating it changes nothing")
    @PostMapping("/queue-entries/{entryId}/claim")
    Assignment claim(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                     @PathVariable UUID workspaceId, @PathVariable UUID entryId) {
        return assignments.claim(token, tenantId, workspaceId, entryId);
    }

    @Operation(summary = "Accept an offer (the offered agent); repeating it changes nothing")
    @PostMapping("/assignments/{assignmentId}/accept")
    Assignment accept(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                      @PathVariable UUID workspaceId, @PathVariable UUID assignmentId) {
        return assignments.accept(token, tenantId, workspaceId, assignmentId);
    }

    @Operation(summary = "Decline an offer (the offered agent); repeating it changes nothing")
    @PostMapping("/assignments/{assignmentId}/decline")
    Assignment decline(@AuthenticationPrincipal Jwt token, @RequestHeader(TENANT) UUID tenantId,
                       @PathVariable UUID workspaceId, @PathVariable UUID assignmentId) {
        return assignments.decline(token, tenantId, workspaceId, assignmentId);
    }
}
