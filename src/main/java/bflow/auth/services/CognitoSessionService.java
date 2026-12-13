package bflow.auth.services;

import bflow.auth.DTO.SessionTokensResponse;
import bflow.auth.security.CognitoIdTokenValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetTokensFromRefreshTokenRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.RevokeTokenRequest;

import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;

/** Keeps Cognito refresh credentials in HttpOnly cookies while preserving
 * stateless, bearer-authenticated calls to the application API. */
@Service
@RequiredArgsConstructor
public class CognitoSessionService {
    private static final String RESTORE_SUFFIX = "/restore";
    private static final String REFRESH_COOKIE = "bflow_refresh";
    private static final String ACCESS_COOKIE = "bflow_access";
    private static final String ID_COOKIE = "bflow_id";

    private final CognitoIdentityProviderClient cognito;
    private final CognitoIdTokenValidator idTokenValidator;
    private final JwtDecoder jwtDecoder;

    @Value("${app.auth.session-cookie-path:/api/v1/auth/session}")
    private String sessionCookiePath;

    @Value("${app.auth.cognito-client-id}")
    private String clientId;
    @Value("${app.auth.refresh-token-validity:5d}")
    private Duration refreshValidity;
    @Value("${app.auth.cookies-secure:true}")
    private boolean secureCookies;

    public SessionTokensResponse establish(Jwt accessJwt, String idToken,
                                           String refreshToken,
                                           HttpServletResponse response) {
        Jwt decodedId = idTokenValidator.validate(idToken);
        if (!accessJwt.getSubject().equals(decodedId.getSubject())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Cognito tokens belong to different users.");
        }
        if (refreshToken.length() > 4096) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid refresh token.");
        }
        software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType result;
        try {
            result = cognito.getTokensFromRefreshToken(
                    GetTokensFromRefreshTokenRequest.builder()
                            .clientId(clientId).refreshToken(refreshToken).build())
                    .authenticationResult();
        } catch (software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException ex) {
            throw mapCognitoFailure(ex);
        } catch (software.amazon.awssdk.core.exception.SdkException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Cognito is temporarily unavailable. Please retry.");
        }
        if (result == null || result.accessToken() == null
                || result.idToken() == null || result.expiresIn() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Cognito returned an incomplete session.");
        }
        Jwt renewedAccess = jwtDecoder.decode(result.accessToken());
        Jwt renewedId = idTokenValidator.validate(result.idToken());
        if (!accessJwt.getSubject().equals(renewedAccess.getSubject())
                || !renewedAccess.getSubject().equals(renewedId.getSubject())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Cognito tokens belong to different users.");
        }
        String sessionRefreshToken = result.refreshToken() == null
                ? refreshToken : result.refreshToken();
        writeCookie(response, REFRESH_COOKIE, sessionRefreshToken,
                sessionCookiePath, refreshValidity);
        writeTokenCookies(response, result.accessToken(), result.idToken(),
                renewedAccess.getExpiresAt());
        return new SessionTokensResponse(result.accessToken(), result.idToken());
    }

    public SessionTokensResponse restore(String refreshToken, String accessToken,
                                         String idToken,
                                         HttpServletResponse response) {
        if (refreshToken == null || refreshToken.isBlank()) {
            clearCookies(response);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "No active session.");
        }
        SessionTokensResponse existing = restoreExistingTokens(accessToken, idToken);
        if (existing != null) {
            return existing;
        }

        try {
            var result = cognito.getTokensFromRefreshToken(
                    GetTokensFromRefreshTokenRequest.builder()
                            .clientId(clientId)
                            .refreshToken(refreshToken)
                            .build()).authenticationResult();
            if (result == null || result.accessToken() == null
                    || result.idToken() == null || result.expiresIn() == null) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "Cognito returned an incomplete session.");
            }
            Jwt access = jwtDecoder.decode(result.accessToken());
            Jwt id = idTokenValidator.validate(result.idToken());
            if (!access.getSubject().equals(id.getSubject())) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "Cognito returned mismatched tokens.");
            }
            if (result.refreshToken() != null) {
                writeCookie(response, REFRESH_COOKIE, result.refreshToken(),
                        sessionCookiePath, refreshValidity);
            }
            writeTokenCookies(response, result.accessToken(), result.idToken(),
                    access.getExpiresAt());
            return new SessionTokensResponse(result.accessToken(), result.idToken());
        } catch (software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException ex) {
            ResponseStatusException failure = mapCognitoFailure(ex);
            if (failure.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                clearCookies(response);
            }
            throw failure;
        } catch (software.amazon.awssdk.core.exception.SdkException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Cognito is temporarily unavailable. Please retry.");
        }
    }

    private SessionTokensResponse restoreExistingTokens(String accessToken,
                                                        String idToken) {
        if (accessToken == null || idToken == null) return null;
        try {
            Jwt access = jwtDecoder.decode(accessToken);
            Jwt id = idTokenValidator.validate(idToken);
            boolean sameUser = access.getSubject().equals(id.getSubject());
            boolean stillValid = access.getExpiresAt() != null
                    && access.getExpiresAt().isAfter(java.time.Instant.now().plusSeconds(30));
            return sameUser && stillValid
                    ? new SessionTokensResponse(accessToken, idToken) : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String restoreCookiePath() {
        return sessionCookiePath + RESTORE_SUFFIX;
    }

    public void revokeAndClear(String refreshToken, HttpServletResponse response) {
        try {
            if (refreshToken != null && !refreshToken.isBlank()) {
                cognito.revokeToken(RevokeTokenRequest.builder()
                        .clientId(clientId).token(refreshToken).build());
            }
        } catch (RuntimeException ignored) {
            // Always clear the browser session; Cognito logout redirect follows.
        } finally {
            clearCookies(response);
        }
    }

    private void writeTokenCookies(HttpServletResponse response, String access,
                                   String id, java.time.Instant expiresAt) {
        Duration maxAge = expiresAt == null ? Duration.ofMinutes(5)
                : Duration.between(java.time.Instant.now(), expiresAt).minusSeconds(5);
        if (maxAge.isNegative() || maxAge.isZero()) maxAge = Duration.ofSeconds(1);
        writeCookie(response, ACCESS_COOKIE, access, restoreCookiePath(), maxAge);
        writeCookie(response, ID_COOKIE, id, restoreCookiePath(), maxAge);
    }

    private void clearCookies(HttpServletResponse response) {
        writeCookie(response, REFRESH_COOKIE, "", sessionCookiePath, Duration.ZERO);
        writeCookie(response, ACCESS_COOKIE, "", restoreCookiePath(), Duration.ZERO);
        writeCookie(response, ID_COOKIE, "", restoreCookiePath(), Duration.ZERO);
    }

    private void writeCookie(HttpServletResponse response, String name,
                             String value, String path, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true).secure(secureCookies).sameSite("Lax")
                .path(path).maxAge(maxAge).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private ResponseStatusException mapCognitoFailure(
            software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException exception) {
        if (exception.statusCode() == 429 || exception.statusCode() >= 500) {
            return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Cognito is temporarily unavailable. Please retry.");
        }
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "Cognito session expired. Please sign in again.");
    }
}
