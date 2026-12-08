package Diaz.Dev.BFlow.subscription.controllers;

import bflow.auth.services.CurrentUserService;
import bflow.common.i18n.MessageService;
import bflow.subscription.dto.CheckoutRequest;
import bflow.subscription.controllers.SubscriptionController;
import bflow.subscription.services.PaymentService;
import bflow.subscription.services.PlanLimitService;
import bflow.subscription.services.SubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionControllerTest {
    private SubscriptionService subscriptionService;
    private PaymentService paymentService;
    private CurrentUserService currentUserService;
    private PlanLimitService planLimitService;
    private MessageService messageService;
    private SubscriptionController controller;
    private Authentication authentication;
    private UUID userId;

    @BeforeEach
    void setUp() {
        subscriptionService = mock(SubscriptionService.class);
        paymentService = mock(PaymentService.class);
        currentUserService = mock(CurrentUserService.class);
        planLimitService = mock(PlanLimitService.class);
        messageService = mock(MessageService.class);
        controller = new SubscriptionController(subscriptionService, paymentService,
                currentUserService, planLimitService, messageService);
        authentication = mock(Authentication.class);
        userId = UUID.randomUUID();
        when(currentUserService.getCurrentUserId(authentication)).thenReturn(userId);
        when(messageService.get(anyString())).thenReturn("ok");
    }

    @Test
    void delegatesSubscriptionEndpointsToServices() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/v1/subscriptions");

        assertNotNull(controller.mySubscriptions(authentication, request));
        assertNotNull(controller.current(authentication, request));
        assertNotNull(controller.createCheckout(
                new CheckoutRequest(UUID.randomUUID()), authentication, request));
        assertNotNull(controller.customerPortal(authentication, request));
        assertNotNull(controller.cancel(UUID.randomUUID(), authentication, request));

        verify(subscriptionService).findMySubscriptions(userId);
        verify(planLimitService).getCurrentSubscriptionInfo(userId);
        verify(paymentService).createCheckout(eq(userId), any(CheckoutRequest.class));
        verify(subscriptionService).customerPortal(userId);
    }
}
