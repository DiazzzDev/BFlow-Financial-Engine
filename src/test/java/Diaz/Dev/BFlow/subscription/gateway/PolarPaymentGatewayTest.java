package Diaz.Dev.BFlow.subscription.gateway;

import bflow.auth.entities.User;
import bflow.subscription.entities.Plan;
import bflow.subscription.entities.Subscription;
import bflow.subscription.enums.BillingPeriod;
import bflow.subscription.gateway.PolarPaymentGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PolarPaymentGatewayTest {
    private RestClient.Builder builder;
    private MockRestServiceServer server;
    private PolarPaymentGateway gateway;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        gateway = new PolarPaymentGateway(builder);
        ReflectionTestUtils.setField(gateway, "environment", "sandbox");
        ReflectionTestUtils.setField(gateway, "accessToken", "test-token");
        ReflectionTestUtils.setField(gateway, "monthlyProductId", "prod-monthly");
        ReflectionTestUtils.setField(gateway, "yearlyProductId", "prod-yearly");
        ReflectionTestUtils.setField(gateway, "appBaseUrl", "http://localhost:5173");
    }

    @Test
    void createsSandboxMonthlyTrialCheckout() {
        User user = User.builder().id(UUID.randomUUID())
                .email("customer@example.com").build();
        Plan plan = new Plan();
        plan.setBillingPeriod(BillingPeriod.MONTHLY);
        server.expect(requestTo("https://sandbox-api.polar.sh/v1/checkouts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(jsonPath("$.products[0]").value("prod-monthly"))
                .andExpect(jsonPath("$.trial_interval_count").value(7))
                .andExpect(jsonPath("$.success_url").value(
                        "http://localhost:5173/billing/success?checkout_id={CHECKOUT_ID}"))
                .andRespond(withSuccess(
                        "{\"id\":\"checkout-1\",\"url\":\"https://checkout.polar.sh/1\"}",
                        MediaType.APPLICATION_JSON));

        var result = gateway.createCheckout(user, plan);

        assertEquals("https://checkout.polar.sh/1", result.checkoutUrl());
        assertEquals("checkout-1", result.checkoutId());
        assertEquals("polar", gateway.provider());
        server.verify();
    }

    @Test
    void createsYearlyCheckoutAgainstProductionHost() {
        ReflectionTestUtils.setField(gateway, "environment", "production");
        Plan plan = new Plan();
        plan.setBillingPeriod(BillingPeriod.YEARLY);
        server.expect(requestTo("https://api.polar.sh/v1/checkouts"))
                .andExpect(jsonPath("$.products[0]").value("prod-yearly"))
                .andRespond(withSuccess(
                        "{\"id\":\"checkout-2\",\"url\":\"https://checkout.polar.sh/2\"}",
                        MediaType.APPLICATION_JSON));

        gateway.createCheckout(User.builder().id(UUID.randomUUID())
                .email("yearly@example.com").build(), plan);

        server.verify();
    }

    @Test
    void cancelsSubscriptionAndCreatesCustomerPortalSession() {
        Subscription subscription = new Subscription();
        subscription.setProviderSubscriptionId("sub-1");
        subscription.setProviderCustomerId("cus-1");
        server.expect(requestTo("https://sandbox-api.polar.sh/v1/subscriptions/sub-1"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(content().json("{\"cancel_at_period_end\":true}"))
                .andRespond(withSuccess());
        server.expect(requestTo("https://sandbox-api.polar.sh/v1/customer-portal/sessions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"customer_id\":\"cus-1\"}"))
                .andRespond(withSuccess("{\"url\":\"https://polar.sh/portal\"}",
                        MediaType.APPLICATION_JSON));

        gateway.cancel(subscription);
        assertEquals("https://polar.sh/portal",
                gateway.createCustomerPortal(subscription));
        server.verify();
    }

    @Test
    void rejectsMissingConfigurationAndInvalidProviderResponses() {
        ReflectionTestUtils.setField(gateway, "accessToken", " ");
        User user = User.builder().id(UUID.randomUUID())
                .email("invalid@example.com").build();
        assertThrows(IllegalStateException.class,
                () -> gateway.createCheckout(user, new Plan()));
        ReflectionTestUtils.setField(gateway, "accessToken", "test-token");
        Plan plan = new Plan();
        plan.setBillingPeriod(BillingPeriod.MONTHLY);
        server.expect(requestTo("https://sandbox-api.polar.sh/v1/checkouts"))
                .andRespond(withSuccess("{\"id\":\"missing-url\"}",
                        MediaType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class,
                () -> gateway.createCheckout(user, plan));
        server.verify();
    }
}
