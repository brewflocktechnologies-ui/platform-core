package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"time"

	chatv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/chat/v1"
	entitlementv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/entitlement/v1"
	featurev1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/feature/v1"
	identityv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/identity/v1"
	organizationv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/organization/v1"
	tenancyv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/tenancy/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/metadata"
	"google.golang.org/protobuf/proto"
)

const shop = "https://shop.example.com"

// widget is a customer's POST from the shop's page: customers use REST only.
func widget(path, session string, body map[string]string) map[string]any {
	encoded, _ := json.Marshal(body)
	request, err := http.NewRequest("POST", env("REST_URL", "http://127.0.0.1:18391")+"/api/v1/chat/widget"+path,
		bytes.NewReader(encoded))
	if err != nil {
		panic(err)
	}
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Origin", shop)
	if session != "" {
		request.Header.Set("X-Chat-Session", session)
	}
	answer := map[string]any{}
	response, err := http.DefaultClient.Do(request)
	if err == nil {
		defer response.Body.Close()
		text, _ := io.ReadAll(response.Body)
		if response.StatusCode == 201 && json.Unmarshal(text, &answer) == nil {
			return answer
		}
		err = fmt.Errorf("%s %s", response.Status, text)
	}
	failed = true
	fmt.Println("FAIL widget", path, err)
	return answer
}

// visit opens a conversation as a new anonymous visitor.
func visit(widgetKey string) string {
	session, _ := widget("/bootstrap", "", map[string]string{"widgetKey": widgetKey, "displayName": "Vera"})["sessionToken"].(string)
	id, _ := widget("/conversations", session, map[string]string{
		"clientMessageId": uuid(), "body": "Hello", "subject": "Order"})["id"].(string)
	return id
}

func uuid() string {
	return fmt.Sprintf("00000000-0000-4000-8000-%012x", time.Now().UnixNano()&0xffffffffffff)
}

// walkChat calls every chat, subscription, feature and user-search operation, in a tenant of its own. The
// signed-in user owns it and is also the agent. The app's workers must be on: they make the offers.
func walkChat(c grpc.ClientConnInterface, signedIn, asAdmin context.Context, userID, email string) {
	invalid := func(name string, err error) { expect(name, codes.InvalidArgument, err) }
	run := fmt.Sprintf("interop-chat-%d", time.Now().UnixNano())

	made, err := tenancyv1.NewTenantRegistryServiceClient(c).CreateTenant(asAdmin, &tenancyv1.CreateTenantRequest{
		IdempotencyKey: run, TenantKey: run, Name: "gRPC chat walk", OwnerUserId: userID})
	expect("CreateTenant for chat", codes.OK, err)
	tenant := made.GetTenant().GetId()
	in := metadata.AppendToOutgoingContext(signedIn, "x-tenant-id", tenant)

	// ---- subscription, features, users ----
	subscriptions := entitlementv1.NewSubscriptionServiceClient(c)
	_, err = subscriptions.GetSubscription(asAdmin, &entitlementv1.GetSubscriptionRequest{TenantId: tenant})
	expect("GetSubscription", codes.OK, err)
	_, err = subscriptions.SetSubscription(asAdmin, &entitlementv1.SetSubscriptionRequest{TenantId: tenant})
	invalid("SetSubscription no plan", err)
	_, err = subscriptions.SetSubscription(asAdmin, &entitlementv1.SetSubscriptionRequest{TenantId: tenant,
		Plan:   entitlementv1.SubscriptionPlan_SUBSCRIPTION_PLAN_PROFESSIONAL,
		Status: entitlementv1.SubscriptionStatus_SUBSCRIPTION_STATUS_ACTIVE})
	expect("SetSubscription", codes.OK, err)
	features := featurev1.NewFeatureServiceClient(c)
	_, err = features.GetMyCapabilities(in, &featurev1.GetMyCapabilitiesRequest{})
	expect("GetMyCapabilities", codes.OK, err)
	_, err = features.GetSupportSettings(signedIn, &featurev1.GetSupportSettingsRequest{TenantId: tenant})
	expect("GetSupportSettings", codes.OK, err)
	_, err = features.SetSupportSettings(signedIn, &featurev1.SetSupportSettingsRequest{TenantId: tenant})
	invalid("SetSupportSettings no mode", err)
	_, err = features.SetSupportSettings(signedIn, &featurev1.SetSupportSettingsRequest{TenantId: tenant,
		Mode: featurev1.SupportMode_SUPPORT_MODE_AI_FIRST})
	expect("SetSupportSettings", codes.OK, err)
	identity := identityv1.NewIdentityServiceClient(c)
	query := "ad"
	if len(email) > 1 {
		query = email[:2]
	}
	found, err := identity.SearchUsers(asAdmin, &identityv1.SearchUsersRequest{Q: query})
	expect("SearchUsers", codes.OK, err)
	fmt.Printf("     %d users found\n", len(found.GetItems()))
	_, err = identity.SearchUsers(asAdmin, &identityv1.SearchUsersRequest{Q: "a"})
	invalid("SearchUsers one letter", err)

	// ---- a workspace with a widget ----
	organizations := organizationv1.NewOrganizationServiceClient(c)
	organization, err := organizations.CreateOrganization(in, &organizationv1.CreateOrganizationRequest{
		IdempotencyKey: run, Name: "Chat"})
	expect("CreateOrganization for chat", codes.OK, err)
	org := organization.GetOrganization().GetId()
	_, err = organizations.AddOrganizationMembership(in, &organizationv1.AddOrganizationMembershipRequest{
		OrganizationId: org, UserId: userID, Role: organizationv1.UnitRole_UNIT_ROLE_ADMIN})
	expect("join the organization", codes.OK, err)
	workspace, err := organizations.CreateWorkspace(in, &organizationv1.CreateWorkspaceRequest{
		OrganizationId: org, IdempotencyKey: run + "-w", Name: "Desk"})
	expect("CreateWorkspace for chat", codes.OK, err)
	ws := workspace.GetWorkspace().GetId()
	_, err = organizationv1.NewWorkspaceServiceClient(c).AddWorkspaceMembership(in, &organizationv1.AddWorkspaceMembershipRequest{
		WorkspaceId: ws, UserId: userID, Role: organizationv1.UnitRole_UNIT_ROLE_ADMIN})
	expect("join the workspace", codes.OK, err)

	setup := chatv1.NewChatSetupServiceClient(c)
	inbox, err := setup.CreateInbox(in, &chatv1.CreateInboxRequest{WorkspaceId: ws, Code: "main", Name: "Inbox"})
	expect("CreateInbox", codes.OK, err)
	box := inbox.GetInbox().GetId()
	_, err = setup.CreateInbox(in, &chatv1.CreateInboxRequest{WorkspaceId: ws, Code: "Bad Code", Name: "x"})
	invalid("CreateInbox bad code", err)
	second, err := setup.CreateInbox(in, &chatv1.CreateInboxRequest{WorkspaceId: ws, Code: "billing", Name: "Billing"})
	expect("CreateInbox second", codes.OK, err)
	_, err = setup.UpdateInbox(in, &chatv1.UpdateInboxRequest{WorkspaceId: ws, InboxId: box, Name: proto.String("  ")})
	invalid("UpdateInbox blank name", err)
	_, err = setup.UpdateInbox(in, &chatv1.UpdateInboxRequest{WorkspaceId: ws, InboxId: box, Name: proto.String("Main")})
	expect("UpdateInbox", codes.OK, err)
	_, err = setup.ListInboxes(in, &chatv1.ListInboxesRequest{WorkspaceId: ws})
	expect("ListInboxes", codes.OK, err)
	_, err = setup.CreateWidgetSite(in, &chatv1.CreateWidgetSiteRequest{WorkspaceId: ws, InboxId: box, Name: "Shop",
		AllowAnonymous: proto.Bool(true)})
	invalid("CreateWidgetSite no origin", err)
	site, err := setup.CreateWidgetSite(in, &chatv1.CreateWidgetSiteRequest{WorkspaceId: ws, InboxId: box, Name: "Shop",
		AllowedOrigins: []string{shop}, AllowAnonymous: proto.Bool(true)})
	expect("CreateWidgetSite", codes.OK, err)
	_, err = setup.ListWidgetSites(in, &chatv1.ListWidgetSitesRequest{WorkspaceId: ws})
	expect("ListWidgetSites", codes.OK, err)
	_, err = setup.UpdateWidgetSite(in, &chatv1.UpdateWidgetSiteRequest{WorkspaceId: ws,
		SiteId: site.GetWidgetSite().GetId(), AllowedOrigins: &chatv1.AllowedOrigins{}})
	invalid("UpdateWidgetSite no origin", err)
	_, err = setup.UpdateWidgetSite(in, &chatv1.UpdateWidgetSiteRequest{WorkspaceId: ws,
		SiteId: site.GetWidgetSite().GetId(), Name: proto.String("Shop 2")})
	expect("UpdateWidgetSite", codes.OK, err)

	// ---- the agent ----
	agents := chatv1.NewChatAgentServiceClient(c)
	_, err = agents.EnrolAgent(in, &chatv1.EnrolAgentRequest{WorkspaceId: ws, UserId: userID})
	invalid("EnrolAgent no capacity", err)
	_, err = agents.EnrolAgent(in, &chatv1.EnrolAgentRequest{WorkspaceId: ws, UserId: userID, MaxConcurrent: proto.Int32(5)})
	expect("EnrolAgent", codes.OK, err)
	_, err = agents.SetInboxAgent(in, &chatv1.SetInboxAgentRequest{WorkspaceId: ws, InboxId: box, UserId: userID})
	invalid("SetInboxAgent no enabled", err)
	_, err = agents.SetInboxAgent(in, &chatv1.SetInboxAgentRequest{WorkspaceId: ws, InboxId: box, UserId: userID,
		Enabled: proto.Bool(true)})
	expect("SetInboxAgent", codes.OK, err)
	tab := uuid()
	_, err = agents.Heartbeat(in, &chatv1.HeartbeatRequest{ClientSessionId: tab})
	expect("Heartbeat", codes.OK, err)
	_, err = agents.SetMyStatus(in, &chatv1.SetMyStatusRequest{})
	invalid("SetMyStatus unspecified", err)
	_, err = agents.SetMyStatus(in, &chatv1.SetMyStatusRequest{Status: chatv1.AgentStatus_AGENT_STATUS_AVAILABLE})
	expect("SetMyStatus", codes.OK, err)
	_, err = agents.GetMyAgent(in, &chatv1.GetMyAgentRequest{})
	expect("GetMyAgent", codes.OK, err)
	_, err = agents.ListAgents(in, &chatv1.ListAgentsRequest{WorkspaceId: ws})
	expect("ListAgents", codes.OK, err)

	// ---- offers ----
	assignments := chatv1.NewChatAssignmentServiceClient(c)
	offer := func() *chatv1.Assignment {
		for range 100 {
			offers, err := agents.ListMyOffers(in, &chatv1.ListMyOffersRequest{})
			if err != nil || len(offers.GetItems()) > 0 {
				expect("ListMyOffers", codes.OK, err)
				if err != nil {
					return nil
				}
				return offers.GetItems()[0]
			}
			time.Sleep(200 * time.Millisecond)
		}
		failed = true
		fmt.Println("FAIL no offer within 20 s")
		return nil
	}
	key := site.GetWidgetSite().GetPublicKey()
	visit(key)
	declined := offer()
	_, err = assignments.DeclineAssignment(in, &chatv1.DeclineAssignmentRequest{WorkspaceId: ws, AssignmentId: declined.GetId()})
	expect("DeclineAssignment", codes.OK, err)
	_, err = assignments.ListQueue(in, &chatv1.ListQueueRequest{WorkspaceId: ws, InboxId: box, Limit: proto.Int32(101)})
	invalid("ListQueue limit 101", err)
	queue, err := assignments.ListQueue(in, &chatv1.ListQueueRequest{WorkspaceId: ws, InboxId: box})
	expect("ListQueue", codes.OK, err)
	if len(queue.GetItems()) > 0 {
		_, err = assignments.ClaimQueueEntry(in, &chatv1.ClaimQueueEntryRequest{WorkspaceId: ws, EntryId: queue.GetItems()[0].GetId()})
		expect("ClaimQueueEntry", codes.OK, err)
	} else {
		failed = true
		fmt.Println("FAIL nothing waiting after the decline")
	}
	conversation := visit(key)
	accepted := offer()
	_, err = assignments.AcceptAssignment(in, &chatv1.AcceptAssignmentRequest{WorkspaceId: ws, AssignmentId: accepted.GetId()})
	expect("AcceptAssignment", codes.OK, err)
	_, err = agents.ListMyConversations(in, &chatv1.ListMyConversationsRequest{})
	expect("ListMyConversations", codes.OK, err)

	// ---- the conversation ----
	conversations := chatv1.NewChatConversationServiceClient(c)
	_, err = conversations.ListConversations(in, &chatv1.ListConversationsRequest{WorkspaceId: ws,
		Lifecycle: chatv1.ConversationLifecycle_CONVERSATION_LIFECYCLE_UNSPECIFIED.Enum()})
	invalid("ListConversations unspecified", err)
	_, err = conversations.ListConversations(in, &chatv1.ListConversationsRequest{WorkspaceId: ws, Limit: proto.Int32(0)})
	invalid("ListConversations limit 0", err)
	_, err = conversations.ListConversations(in, &chatv1.ListConversationsRequest{WorkspaceId: ws,
		Lifecycle: chatv1.ConversationLifecycle_CONVERSATION_LIFECYCLE_OPEN.Enum()})
	expect("ListConversations", codes.OK, err)
	_, err = conversations.GetConversation(in, &chatv1.GetConversationRequest{WorkspaceId: ws, ConversationId: conversation})
	expect("GetConversation", codes.OK, err)
	_, err = conversations.SendMessage(in, &chatv1.SendMessageRequest{WorkspaceId: ws, ConversationId: conversation,
		ClientMessageId: uuid(), Body: "  "})
	invalid("SendMessage blank", err)
	_, err = conversations.SendMessage(in, &chatv1.SendMessageRequest{WorkspaceId: ws, ConversationId: conversation,
		ClientMessageId: uuid(), Body: "Hi"})
	expect("SendMessage", codes.OK, err)
	_, err = conversations.ListMessages(in, &chatv1.ListMessagesRequest{WorkspaceId: ws, ConversationId: conversation,
		BeforeSeq: proto.Int64(-1)})
	invalid("ListMessages negative seq", err)
	_, err = conversations.ListMessages(in, &chatv1.ListMessagesRequest{WorkspaceId: ws, ConversationId: conversation,
		BeforeSeq: proto.Int64(3), AfterSeq: proto.Int64(1)})
	invalid("ListMessages both directions", err)
	_, err = conversations.ListMessages(in, &chatv1.ListMessagesRequest{WorkspaceId: ws, ConversationId: conversation})
	expect("ListMessages", codes.OK, err)
	_, err = conversations.SetReadCursor(in, &chatv1.SetReadCursorRequest{WorkspaceId: ws, ConversationId: conversation})
	invalid("SetReadCursor no seq", err)
	_, err = conversations.SetReadCursor(in, &chatv1.SetReadCursorRequest{WorkspaceId: ws, ConversationId: conversation,
		LastReadSeq: proto.Int64(1)})
	expect("SetReadCursor", codes.OK, err)
	_, err = conversations.SetDeliveredCursor(in, &chatv1.SetDeliveredCursorRequest{WorkspaceId: ws,
		ConversationId: conversation, LastDeliveredSeq: proto.Int64(-1)})
	invalid("SetDeliveredCursor negative", err)
	_, err = conversations.SetDeliveredCursor(in, &chatv1.SetDeliveredCursorRequest{WorkspaceId: ws,
		ConversationId: conversation, LastDeliveredSeq: proto.Int64(1)})
	expect("SetDeliveredCursor", codes.OK, err)
	_, err = conversations.SetTyping(in, &chatv1.SetTypingRequest{WorkspaceId: ws, ConversationId: conversation})
	invalid("SetTyping no value", err)
	_, err = conversations.SetTyping(in, &chatv1.SetTypingRequest{WorkspaceId: ws, ConversationId: conversation,
		Typing: proto.Bool(true)})
	expect("SetTyping", codes.OK, err)
	_, err = chatv1.NewChatRealtimeServiceClient(c).CreateRealtimeToken(in, &chatv1.CreateRealtimeTokenRequest{})
	expect("CreateRealtimeToken", codes.OK, err)
	_, err = conversations.TransferConversation(in, &chatv1.TransferConversationRequest{WorkspaceId: ws,
		ConversationId: conversation, ToInboxId: "billing"})
	invalid("TransferConversation bad id", err)
	_, err = conversations.TransferConversation(in, &chatv1.TransferConversationRequest{WorkspaceId: ws,
		ConversationId: conversation, ToInboxId: second.GetInbox().GetId()})
	expect("TransferConversation", codes.OK, err)
	_, err = conversations.CloseConversation(in, &chatv1.CloseConversationRequest{WorkspaceId: ws, ConversationId: conversation})
	expect("CloseConversation", codes.OK, err)
	_, err = agents.Disconnect(in, &chatv1.DisconnectRequest{ClientSessionId: tab})
	expect("Disconnect", codes.OK, err)
}
