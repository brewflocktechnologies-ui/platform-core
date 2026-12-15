package com.brewflock.platformservice.identity.internal;

import com.brewflock.platformservice.identity.IdentityFacade;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Finding a platform user, for choosing a tenant owner or member. SecurityConfig: platform administrators only. */
@RestController
@RequestMapping("/api/v1/platform/users")
@SecurityRequirement(name = "bearer")
class UserSearchController {

    private static final int LIMIT = 20;

    record UserHit(UUID id, String displayName, String email) {
    }

    record UserHits(List<UserHit> items) {
    }

    private final IdentityFacade identity;
    private final JdbcClient jdbc;

    UserSearchController(IdentityFacade identity, JdbcClient jdbc) {
        this.identity = identity;
        this.jdbc = jdbc;
    }

    @Operation(summary = "Active users whose e-mail starts with the text",
            description = "At most 20, ordered by e-mail. Ids, names and e-mail only.")
    @ApiResponse(responseCode = "200", description = "items: id, displayName, email")
    @ApiResponse(responseCode = "400", description = "q is shorter than 2 or longer than 100 characters")
    @ApiResponse(responseCode = "403", description = "Not a platform administrator")
    @GetMapping
    UserHits search(@AuthenticationPrincipal Jwt token,
                                                @RequestParam @NotBlank @Size(min = 2, max = 100) String q) {
        identity.resolve(token);
        String prefix = q.strip().toLowerCase(java.util.Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<UserHit> items = jdbc.sql("SELECT id, display_name, email FROM platform.platform_user "
                        + "WHERE status = 'ACTIVE' AND lower(email) LIKE :prefix ESCAPE '\\' ORDER BY lower(email) LIMIT :limit")
                .param("prefix", prefix).param("limit", LIMIT)
                .query((rs, i) -> new UserHit(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("email")))
                .list();
        return new UserHits(items);
    }
}
