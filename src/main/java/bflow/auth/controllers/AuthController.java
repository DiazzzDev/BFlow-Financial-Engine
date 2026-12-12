package bflow.auth.controllers;

import bflow.auth.DTO.Record.SyncUserRequest;
import bflow.auth.DTO.Record.SyncUserResponse;
import bflow.auth.services.AuthSyncService;
import bflow.auth.services.CognitoAdminService;
import bflow.auth.services.CurrentUserService;
import bflow.auth.services.CognitoSessionService;
import bflow.auth.DTO.SessionEstablishRequest;
import bflow.auth.DTO.SessionTokensResponse;
import bflow.auth.DTO.SetPasswordRequest;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.CookieValue;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import org.springframework.security.core.Authentication;

/**
 * REST controller responsible for authentication synchronization operations.
 */
@Tag(name = "Authentication", description = "Synchronization of authenticated users via Cognito")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {
    private static final String NO_STORE = "no-store";

    /**
     * Service responsible for synchronizing Cognito users.
     */
    private final AuthSyncService authSyncService;
    private final CognitoAdminService cognitoAdminService;
    private final CurrentUserService currentUserService;
    private final CognitoSessionService cognitoSessionService;

    @Value("${app.auth.allowed-origins:http://localhost:5173,http://127.0.0.1:5173,https://www.bflow-studio.com}")
    private List<String> allowedSessionOrigins;

    /**
     * Synchronizes the authenticated Cognito user with the local database
     * and returns the initial session data required by the client.
     *
     * @param jwt authenticated JWT token
     * @param request synchronization request payload
     * @return synchronization result with initial session data
     */
    @Operation(
            summary = "Synchronizes the authenticated user",
            description = "Takes the JWT issued by Cognito, creates or updates the corresponding "
                    + "user in the local database, and returns the initial session data needed "
                    + "by the client (profile, wallets, etc.)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "User synchronized successfully"),
            @ApiResponse(responseCode = "401", description = "Invalid or missing JWT token")
    })
    @PostMapping("/sync")
    public SyncUserResponse sync(
            @AuthenticationPrincipal final Jwt jwt,
            @RequestBody final SyncUserRequest request
    ) {
        log.debug("Auth sync initiated");
        return authSyncService.synchronize(jwt, request);
    }

    /** Sets a local password while retaining the current federated identity. */
    @PostMapping("/password")
    public void setPassword(@Valid @RequestBody final SetPasswordRequest request,
                            final Authentication authentication) {
        var user = currentUserService.getCurrentUser(authentication);
        cognitoAdminService.setPermanentPassword(user.getCognitoSub(),
                request.password());
    }

    /** Stores a Cognito refresh token in a scoped HttpOnly cookie. */
    @PostMapping("/session")
    public SessionTokensResponse establishSession(@AuthenticationPrincipal Jwt accessJwt,
                                 @Valid @RequestBody SessionEstablishRequest request,
                                 HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        return cognitoSessionService.establish(accessJwt, request.idToken(),
                request.refreshToken(), response);
    }

    /** Restores short-lived credentials to memory without exposing the refresh token. */
    @PostMapping("/session/restore")
    public SessionTokensResponse restoreSession(
            @CookieValue(name = "bflow_refresh", required = false) String refreshToken,
            @CookieValue(name = "bflow_access", required = false) String accessToken,
            @CookieValue(name = "bflow_id", required = false) String idToken,
            HttpServletRequest request, HttpServletResponse response) {
        requireTrustedBrowserOrigin(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        return cognitoSessionService.restore(refreshToken, accessToken, idToken,
                response);
    }

    /** Revokes this web client's refresh token and clears scoped session cookies. */
    @PostMapping("/session/logout")
    public void logoutSession(
            @CookieValue(name = "bflow_refresh", required = false) String refreshToken,
            HttpServletRequest request, HttpServletResponse response) {
        requireTrustedBrowserOrigin(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        cognitoSessionService.revokeAndClear(refreshToken, response);
        response.setStatus(HttpStatus.NO_CONTENT.value());
    }

    private void requireTrustedBrowserOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || !allowedSessionOrigins.contains(origin)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Untrusted session request origin.");
        }
    }
}
