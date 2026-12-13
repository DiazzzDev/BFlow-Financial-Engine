package bflow.auth.security;

import bflow.common.i18n.MessageService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

class CognitoIdTokenValidatorWiringTest {

    @Test
    void usesTheQualifiedDecoderInsteadOfThePrimaryAccessTokenDecoder() {
        Jwt expectedIdToken = Jwt.withTokenValue("id-token")
                .header("alg", "RS256")
                .subject("user-123")
                .issuer("https://issuer.example")
                .audience(List.of("web-client"))
                .claim("token_use", "id")
                .build();
        JwtDecoder idTokenDecoder = token -> expectedIdToken;
        JwtDecoder primaryAccessTokenDecoder = token -> {
            throw new JwtException("The access-token decoder must not decode IDs.");
        };

        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("test", Map.of(
                            "app.auth.cognito-client-id", "web-client"
                    ))
            );
            context.registerBean(PropertySourcesPlaceholderConfigurer.class);
            context.registerBean(MessageService.class, () -> mock(MessageService.class));
            context.registerBean("jwtDecoder", JwtDecoder.class,
                    () -> primaryAccessTokenDecoder,
                    definition -> definition.setPrimary(true));
            context.registerBean("cognitoIdTokenDecoder", JwtDecoder.class,
                    () -> idTokenDecoder);
            context.register(CognitoIdTokenValidator.class);
            context.refresh();

            CognitoIdTokenValidator validator = context.getBean(
                    CognitoIdTokenValidator.class
            );
            assertSame(expectedIdToken, validator.validate("fresh-id-token"));
        }
    }
}
