package bflow.auth.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Configuration for Cognito JWT validation.
 */
@Configuration
public class CognitoJwtConfig {

    /**
     * Cognito issuer URI.
     */
    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}")
    private String issuerUri;

    /**
     * Creates a decoder for Cognito ID tokens.
     *
     * @return configured JWT decoder
     */
    @Bean("cognitoIdTokenDecoder")
    public JwtDecoder cognitoIdTokenDecoder() {
        String jwkSetUri = issuerUri + "/.well-known/jwks.json";
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(jwkSetUri)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuerUri));
        return decoder;
    }

    /** Main API accepts Cognito access tokens only, never ID tokens. */
    @Bean
    @Primary
    public JwtDecoder jwtDecoder() {
        String jwkSetUri = issuerUri + "/.well-known/jwks.json";
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(jwkSetUri)
                .build();
        OAuth2TokenValidator<org.springframework.security.oauth2.jwt.Jwt> accessTokenValidator = jwt ->
                "access".equals(jwt.getClaimAsString("token_use"))
                        ? org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success()
                        : org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "Cognito access token required", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuerUri), accessTokenValidator));
        return decoder;
    }
}
