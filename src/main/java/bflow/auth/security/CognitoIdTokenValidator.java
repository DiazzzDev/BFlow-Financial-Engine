package bflow.auth.security;

import bflow.common.i18n.MessageService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Validates Cognito ID tokens using the configured JWT decoder.
 */
@Component
public class CognitoIdTokenValidator {

    /** Service for resolving localized messages. */
    private final MessageService messageService;

    /**
     * Decoder used to validate Cognito ID tokens.
     */
    private final JwtDecoder idTokenDecoder;

    public CognitoIdTokenValidator(
            final MessageService messageService,
            @Qualifier("cognitoIdTokenDecoder") final JwtDecoder idTokenDecoder
    ) {
        this.messageService = messageService;
        this.idTokenDecoder = idTokenDecoder;
    }

    @Value("${app.auth.cognito-client-id}")
    private String cognitoClientId;

    /**
     * Validates the provided Cognito ID token.
     *
     * @param idToken token to validate
     * @return decoded JWT
     */
    public Jwt validate(final String idToken) {
        try {
            Jwt jwt = idTokenDecoder.decode(idToken);
            if (!"id".equals(jwt.getClaimAsString("token_use"))
                    || !jwt.getAudience().contains(cognitoClientId)) {
                throw new IllegalArgumentException("Invalid Cognito ID token.");
            }
            return jwt;
        } catch (JwtException e) {
            throw new IllegalArgumentException(
                    messageService.get("auth.invalidIdToken"), e
            );
        }
    }
}
