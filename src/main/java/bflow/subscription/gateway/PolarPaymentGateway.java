package bflow.subscription.gateway;

import bflow.auth.entities.User;
import bflow.subscription.entities.Plan;
import bflow.subscription.entities.Subscription;
import bflow.subscription.enums.BillingPeriod;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** Polar checkout adapter. Polar's official Java SDK is not available. */
@Component
@RequiredArgsConstructor
public class PolarPaymentGateway implements PaymentGateway {
    private static final String PRODUCTION_ENVIRONMENT = "production";
    private static final String PRODUCTION_BASE_URL = "https://api.polar.sh";
    private static final String SANDBOX_BASE_URL =
            "https://sandbox-api.polar.sh";
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final RestClient.Builder restClientBuilder;

    @Value("${polar.environment:sandbox}")
    private String environment;
    @Value("${polar.access-token:}")
    private String accessToken;
    @Value("${polar.product-id-pro-monthly:}")
    private String monthlyProductId;
    @Value("${polar.product-id-pro-yearly:}")
    private String yearlyProductId;
    @Value("${polar.app-base-url:http://localhost:5173}")
    private String appBaseUrl;

    @Override
    public String provider() {
        return "polar";
    }

    @Override
    public GatewayCheckout createCheckout(final User user, final Plan plan) {
        String productId = productIdFor(plan);
        if (accessToken.isBlank() || productId.isBlank()) {
            throw new IllegalStateException("Polar is not configured");
        }
        String baseUrl = baseUrl();
        Map<String, Object> body = Map.of(
                "products", List.of(productId),
                "customer_email", user.getEmail(),
                "external_customer_id", user.getId().toString(),
                "metadata", Map.of("userId", user.getId().toString()),
                "success_url", appBaseUrl
                        + "/billing/success?checkout_id={CHECKOUT_ID}",
                "return_url", appBaseUrl + "/pricing",
                "allow_trial", true,
                "trial_interval", "day",
                "trial_interval_count", 7
        );
        JsonNode response = restClientBuilder.baseUrl(baseUrl).build().post()
                .uri("/v1/checkouts")
                .header(AUTHORIZATION_HEADER, BEARER_PREFIX + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(JsonNode.class);
        if (response == null || response.path("id").isMissingNode()
                || response.path("url").isMissingNode()) {
            throw new IllegalStateException("Polar returned an invalid checkout");
        }
        return new GatewayCheckout(response.path("url").asText(),
                response.path("id").asText(), true);
    }

    @Override
    public void cancel(final Subscription subscription) {
        if (subscription.getProviderSubscriptionId() == null) {
            throw new IllegalStateException("Polar subscription is not linked");
        }
        restClientBuilder.baseUrl(baseUrl()).build().patch()
                .uri("/v1/subscriptions/{id}", subscription.getProviderSubscriptionId())
                .header(AUTHORIZATION_HEADER, BEARER_PREFIX + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("cancel_at_period_end", true))
                .retrieve().toBodilessEntity();
    }

    /** Creates a short-lived Polar customer-portal session. */
    public String createCustomerPortal(final Subscription subscription) {
        if (subscription.getProviderCustomerId() == null) {
            throw new IllegalStateException("Polar customer is not linked");
        }
        JsonNode response = restClientBuilder.baseUrl(baseUrl()).build().post()
                .uri("/v1/customer-portal/sessions")
                .header(AUTHORIZATION_HEADER, BEARER_PREFIX + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customer_id", subscription.getProviderCustomerId()))
                .retrieve().body(JsonNode.class);
        if (response == null || response.path("url").isMissingNode()) {
            throw new IllegalStateException("Polar returned an invalid portal URL");
        }
        return response.path("url").asText();
    }

    private String productIdFor(final Plan plan) {
        return plan.getBillingPeriod() == BillingPeriod.YEARLY
                ? yearlyProductId : monthlyProductId;
    }

    private String baseUrl() {
        return PRODUCTION_ENVIRONMENT.equalsIgnoreCase(environment)
                ? PRODUCTION_BASE_URL : SANDBOX_BASE_URL;
    }
}
