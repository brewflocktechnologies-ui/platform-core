// Calls platform-core's gRPC API from Go and checks the answers and refusals. It only reads, except that the
// first call provisions the token's user. CREATE=1 also creates one organization in TENANT_ID and, with
// ADMIN_TOKEN, a tenant in which it calls every tenancy and organization operation (walk.go), and in another every chat, subscription, feature and user-search
// operation (walkchat.go; REST_URL is where the widget's REST routes are, http://127.0.0.1:18391 by default).
//
//	TOKEN=<access token> [ADMIN_TOKEN=<platform administrator's>] [GRPC_TARGET=127.0.0.1:80] [GRPC_AUTHORITY=grpc.platform.localhost] go run .
package main

import (
	"context"
	"fmt"
	"os"
	"strings"
	"time"

	identityv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/identity/v1"
	organizationv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/organization/v1"
	tenancyv1 "github.com/brewflocktechnologies-ui/platform-core/gen/platform/tenancy/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	health "google.golang.org/grpc/health/grpc_health_v1"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/status"
)

var failed bool

func expect(name string, want codes.Code, err error) {
	got := status.Code(err)
	verdict := "ok  "
	if got != want {
		verdict, failed = "FAIL", true
	}
	fmt.Printf("%s %-32s %v %s\n", verdict, name, got, status.Convert(err).Message())
}

func env(name, otherwise string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return otherwise
}

func main() {
	options := []grpc.DialOption{grpc.WithTransportCredentials(insecure.NewCredentials())}
	if authority := os.Getenv("GRPC_AUTHORITY"); authority != "" {
		options = append(options, grpc.WithAuthority(authority))
	}
	connection, err := grpc.NewClient(env("GRPC_TARGET", "127.0.0.1:9095"), options...)
	if err != nil {
		panic(err)
	}
	defer connection.Close()

	root, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	signedIn := metadata.AppendToOutgoingContext(root, "authorization", "Bearer "+os.Getenv("TOKEN"))

	_, err = health.NewHealthClient(connection).Check(root, &health.HealthCheckRequest{})
	expect("health without a token", codes.OK, err)

	identity := identityv1.NewIdentityServiceClient(connection)
	_, err = identity.GetMe(root, &identityv1.GetMeRequest{})
	expect("GetMe without a token", codes.Unauthenticated, err)
	me, err := identity.GetMe(signedIn, &identityv1.GetMeRequest{})
	expect("GetMe", codes.OK, err)
	fmt.Printf("     user %s %s, email set: %t\n", me.GetUserId(), me.GetStatus(), me.Email != nil)

	soon, stop := context.WithTimeout(signedIn, time.Microsecond)
	defer stop()
	_, err = identity.GetMe(soon, &identityv1.GetMeRequest{})
	expect("GetMe past its deadline", codes.DeadlineExceeded, err)

	tenancy := tenancyv1.NewTenancyServiceClient(connection)
	mine, err := tenancy.ListMyTenants(signedIn, &tenancyv1.ListMyTenantsRequest{})
	expect("ListMyTenants", codes.OK, err)
	tooMany := int32(101)
	_, err = tenancy.ListMyTenants(signedIn, &tenancyv1.ListMyTenantsRequest{Size: &tooMany})
	expect("ListMyTenants size 101", codes.InvalidArgument, err)
	_, err = tenancyv1.NewTenantRegistryServiceClient(connection).ListTenants(signedIn, &tenancyv1.ListTenantsRequest{})
	expect("ListTenants, not an admin", codes.PermissionDenied, err)

	if admin := os.Getenv("ADMIN_TOKEN"); admin != "" {
		asAdmin := metadata.AppendToOutgoingContext(root, "authorization", "Bearer "+admin)
		all, err := tenancyv1.NewTenantRegistryServiceClient(connection).ListTenants(asAdmin, &tenancyv1.ListTenantsRequest{})
		expect("ListTenants, admin", codes.OK, err)
		_, err = tenancyv1.NewTenantRegistryServiceClient(connection).ListTenants(asAdmin,
			&tenancyv1.ListTenantsRequest{Query: strings.Repeat("x", 101)})
		expect("ListTenants search too long", codes.InvalidArgument, err)
		if len(all.GetItems()) > 0 && all.GetItems()[0].GetCreateTime() == nil {
			failed = true
			fmt.Println("FAIL no create_time")
		}
	}

	tenant := os.Getenv("TENANT_ID")
	if tenant == "" && len(mine.GetItems()) > 0 {
		tenant = mine.GetItems()[0].GetTenantId()
	}
	organizations := organizationv1.NewOrganizationServiceClient(connection)
	_, err = organizations.ListOrganizations(signedIn, &organizationv1.ListOrganizationsRequest{})
	expect("ListOrganizations, no tenant", codes.InvalidArgument, err)
	if tenant == "" {
		fmt.Println("     no tenant: the organization calls are skipped")
	} else {
		inTenant := metadata.AppendToOutgoingContext(signedIn, "x-tenant-id", tenant)
		_, err = organizations.ListOrganizations(inTenant, &organizationv1.ListOrganizationsRequest{})
		expect("ListOrganizations", codes.OK, err)
		_, err = organizations.ListOrganizations(metadata.AppendToOutgoingContext(signedIn, "x-tenant-id",
			"00000000-0000-0000-0000-000000000000"), &organizationv1.ListOrganizationsRequest{})
		expect("ListOrganizations, another tenant", codes.PermissionDenied, err)
		// Refused only if the native binary still sees the constraints
		_, err = organizations.CreateOrganization(inTenant, &organizationv1.CreateOrganizationRequest{
			IdempotencyKey: "interop-blank", Name: "  "})
		expect("CreateOrganization blank name", codes.InvalidArgument, err)
		_, err = organizations.CreateOrganization(inTenant, &organizationv1.CreateOrganizationRequest{
			IdempotencyKey: "short", Name: "gRPC interop"})
		expect("CreateOrganization short key", codes.InvalidArgument, err)
		if os.Getenv("CREATE") == "1" {
			request := &organizationv1.CreateOrganizationRequest{
				IdempotencyKey: fmt.Sprintf("interop-%d", time.Now().UnixNano()), Name: "gRPC interop"}
			created, err := organizations.CreateOrganization(inTenant, request)
			expect("CreateOrganization", codes.OK, err)
			again, err := organizations.CreateOrganization(inTenant, request)
			expect("CreateOrganization repeated", codes.OK, err)
			read, err := organizations.GetOrganization(inTenant, &organizationv1.GetOrganizationRequest{
				OrganizationId: created.GetOrganization().GetId()})
			expect("GetOrganization", codes.OK, err)
			if !created.GetCreated() || again.GetCreated() ||
				read.GetOrganization().GetStatus() != organizationv1.OrganizationStatus_ORGANIZATION_STATUS_ACTIVE {
				failed = true
				fmt.Println("FAIL idempotency or enum")
			}
		}
	}

	if admin := os.Getenv("ADMIN_TOKEN"); admin != "" && os.Getenv("CREATE") == "1" {
		through := grpc.ClientConnInterface(connection)
		walk(&through, signedIn, metadata.AppendToOutgoingContext(root, "authorization", "Bearer "+admin),
			me.GetUserId())
		walkChat(connection, signedIn, metadata.AppendToOutgoingContext(root, "authorization", "Bearer "+admin),
			me.GetUserId(), me.GetEmail())
	}

	if failed {
		os.Exit(1)
	}
}
