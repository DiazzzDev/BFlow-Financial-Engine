package bflow.auth.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityConfigTest {

    @Test
    void onlyBearerRequestsAndSignedWebhookPathsAreExemptFromCsrf() {
        MockHttpServletRequest bearerRequest = request("/api/v1/transactions");
        bearerRequest.addHeader("Authorization", "Bearer token");

        assertTrue(SecurityConfig.isCsrfExempt(bearerRequest));
        assertFalse(SecurityConfig.isCsrfExempt(request(
                "/api/v1/transactions")));
        assertTrue(SecurityConfig.isCsrfExempt(request(
                "/api/v1/webhooks/wompi")));
        assertTrue(SecurityConfig.isCsrfExempt(request(
                "/api/v1/webhooks/polar")));
        assertTrue(SecurityConfig.isCsrfExempt(request("/webhooks/polar")));
        assertFalse(SecurityConfig.isCsrfExempt(request(
                "/api/v1/webhooks/other")));
    }

    private static MockHttpServletRequest request(final String path) {
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        return request;
    }
}
