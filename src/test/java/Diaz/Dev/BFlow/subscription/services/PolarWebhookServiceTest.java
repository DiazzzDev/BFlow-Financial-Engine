package Diaz.Dev.BFlow.subscription.services;

import bflow.auth.entities.User;
import bflow.auth.repository.RepositoryUser;
import bflow.subscription.entities.Plan;
import bflow.subscription.entities.Subscription;
import bflow.subscription.enums.SubscriptionStatus;
import bflow.subscription.repository.RepositoryProcessedPaymentEvent;
import bflow.subscription.repository.RepositorySubscription;
import bflow.subscription.services.PolarWebhookService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PolarWebhookServiceTest {
    private static final String WEBHOOK_SECRET = "test-webhook-secret";
    private static final String EVENT_ID = "evt-123";
    private static final UUID USER_ID = UUID.randomUUID();

    private RepositoryProcessedPaymentEvent eventRepository;
    private RepositorySubscription subscriptionRepository;
    private RepositoryUser userRepository;
    private PolarWebhookService service;
    private User user;
    private Subscription subscription;

    @BeforeEach
    void setUp() {
        eventRepository = mock(RepositoryProcessedPaymentEvent.class);
        subscriptionRepository = mock(RepositorySubscription.class);
        userRepository = mock(RepositoryUser.class);
        service = new PolarWebhookService(new ObjectMapper(), eventRepository,
                subscriptionRepository, userRepository);
        ReflectionTestUtils.setField(service, "webhookSecret", WEBHOOK_SECRET);

        user = User.builder().id(USER_ID).email("owner@example.com").build();
        Plan pro = new Plan();
        pro.setCode("PRO");
        subscription = new Subscription();
        subscription.setId(UUID.randomUUID());
        subscription.setUser(user);
        subscription.setPlan(pro);
        subscription.setStatus(SubscriptionStatus.PENDING_ACTIVATION);
        subscription.setAutoRenew(true);

        when(eventRepository.recordIfNew(anyString(), anyString())).thenReturn(1);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(subscriptionRepository.findByProviderSubscriptionId("sub-1"))
                .thenReturn(Optional.of(subscription));
    }

    @Test
    void validTrialEventStoresProviderStateAndReplacesFreeSubscription() {
        Plan freePlan = new Plan();
        freePlan.setCode("FREE");
        Subscription freeSubscription = new Subscription();
        freeSubscription.setId(UUID.randomUUID());
        freeSubscription.setPlan(freePlan);
        freeSubscription.setStatus(SubscriptionStatus.ACTIVE);
        when(subscriptionRepository.findByUserIdAndStatus(USER_ID,
                SubscriptionStatus.ACTIVE)).thenReturn(Optional.of(freeSubscription));

        String trialEnd = "2026-12-14T12:00:00Z";
        String periodEnd = "2027-01-07T12:00:00Z";
        String body = event("subscription.created",
                "\"id\":\"sub-1\",\"customer_id\":\"cus-1\","
                        + "\"product_id\":\"prod-1\",\"status\":\"trialing\","
                        + "\"trial_end\":\"" + trialEnd + "\","
                        + "\"current_period_end\":\"" + periodEnd + "\","
                        + "\"metadata\":{\"userId\":\"" + USER_ID + "\"}" );

        process(body, EVENT_ID);

        assertEquals("polar", subscription.getProvider());
        assertEquals("sub-1", subscription.getProviderSubscriptionId());
        assertEquals("cus-1", subscription.getProviderCustomerId());
        assertEquals("prod-1", subscription.getProviderProductId());
        assertEquals(Instant.parse(trialEnd), subscription.getTrialEndsAt());
        assertEquals(Instant.parse(periodEnd), subscription.getCurrentPeriodEnd());
        assertEquals(Instant.parse(trialEnd), subscription.getNextBillingAt());
        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertEquals(SubscriptionStatus.CANCELED, freeSubscription.getStatus());
        assertFalse(freeSubscription.isAutoRenew());
        verify(subscriptionRepository).save(subscription);
        verify(subscriptionRepository).saveAndFlush(freeSubscription);
    }

    @Test
    void duplicateEventIsIgnoredAfterSignatureValidation() {
        when(eventRepository.recordIfNew(EVENT_ID, "subscription.active"))
                .thenReturn(0);
        String body = event("subscription.active", "\"id\":\"sub-1\"");

        process(body, EVENT_ID);

        verify(userRepository, never()).findById(any());
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    void rejectsInvalidAndExpiredSignaturesBeforeRecordingEvent() {
        String body = event("subscription.active", "\"id\":\"sub-1\"");
        String now = Long.toString(Instant.now().getEpochSecond());

        assertThrows(SecurityException.class,
                () -> service.process(body, EVENT_ID, now, "v1,invalid"));
        assertThrows(SecurityException.class,
                () -> service.process(body, EVENT_ID, "not-a-time", "v1,invalid"));
        String expired = Long.toString(Instant.now().minusSeconds(301).getEpochSecond());
        assertThrows(SecurityException.class,
                () -> service.process(body, EVENT_ID, expired, "v1,invalid"));
        verify(eventRepository, never()).recordIfNew(anyString(), anyString());
    }

    @Test
    void appliesPastDueIncompleteExpiredAndUncanceledStatuses() {
        applyStatus("subscription.updated", "past_due",
                SubscriptionStatus.PAST_DUE);
        applyStatus("subscription.updated", "incomplete_expired",
                SubscriptionStatus.EXPIRED);
        assertFalse(subscription.isAutoRenew());
        applyStatus("subscription.updated", "incomplete",
                SubscriptionStatus.PENDING_ACTIVATION);
        subscription.setCanceledAt(Instant.now());
        subscription.setEndsAt(Instant.now());
        subscription.setCancelAtPeriodEnd(true);
        subscription.setAutoRenew(false);

        String body = event("subscription.uncanceled", "\"id\":\"sub-1\"");
        process(body, "evt-uncanceled");

        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertNull(subscription.getCanceledAt());
        assertNull(subscription.getEndsAt());
        assertFalse(subscription.isCancelAtPeriodEnd());
        assertTrue(subscription.isAutoRenew());
    }

    @Test
    void keepsCanceledSubscriptionActiveThroughPaidPeriodAndRevokesImmediately() {
        String futureEnd = Instant.now().plusSeconds(3600).toString();
        String activeBody = event("subscription.canceled",
                "\"id\":\"sub-1\",\"ends_at\":\"" + futureEnd + "\"");
        process(activeBody, "evt-canceled-future");
        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertFalse(subscription.isAutoRenew());

        String revokeBody = event("subscription.revoked",
                "\"subscription_id\":\"sub-1\"");
        process(revokeBody, "evt-revoked");
        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        assertTrue(subscription.getEndsAt() != null);
        assertFalse(subscription.isAutoRenew());
    }

    @Test
    void fallsBackToCustomerEmailAndPendingCheckoutWhenMetadataIsMalformed() {
        when(userRepository.findByEmail("owner@example.com"))
                .thenReturn(Optional.of(user));
        when(subscriptionRepository.findByProviderSubscriptionId("bad-user-id"))
                .thenReturn(Optional.empty());
        when(subscriptionRepository.findByCheckoutReferenceAndStatus("co-1",
                SubscriptionStatus.PENDING_ACTIVATION))
                .thenReturn(Optional.of(subscription));
        String body = "{\"type\":\"subscription.active\",\"data\":{"
                + "\"id\":\"bad-user-id\",\"checkout_id\":\"co-1\","
                + "\"status\":\"active\",\"customer_email\":"
                + "\"owner@example.com\",\"metadata\":{\"userId\":\"bad-id\"}}}";

        process(body, "evt-email-fallback");

        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        verify(subscriptionRepository).save(subscription);
    }

    @Test
    void skipsOlderProviderEventsAndRejectsUnresolvedUsers() {
        subscription.setProviderEventAt(Instant.parse("2026-12-06T00:00:00Z"));
        String oldEvent = "{\"type\":\"subscription.active\","
                + "\"timestamp\":\"2026-12-05T00:00:00Z\",\"data\":{"
                + "\"id\":\"sub-1\",\"metadata\":{\"userId\":\""
                + USER_ID + "\"}}}";
        process(oldEvent, "evt-old");
        verify(subscriptionRepository, never()).save(any());

        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());
        String noUser = event("subscription.active",
                "\"id\":\"sub-1\",\"metadata\":{\"userId\":\""
                        + USER_ID + "\"}");
        assertThrows(IllegalStateException.class,
                () -> process(noUser, "evt-no-user"));
    }

    @Test
    void rejectsMalformedPayloadsAndMissingEventTypes() {
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        String malformed = "{";
        assertThrows(IllegalArgumentException.class, () -> service.process(
                malformed, "evt-malformed", timestamp,
                signature(malformed, "evt-malformed", timestamp, WEBHOOK_SECRET)));
        String noType = "{\"data\":{}}";
        assertThrows(IllegalArgumentException.class, () -> service.process(
                noType, "evt-no-type", timestamp,
                signature(noType, "evt-no-type", timestamp, WEBHOOK_SECRET)));
        verifyNoInteractions(eventRepository);
    }

    @Test
    void rejectsEventsWhenNoMatchingSubscriptionCanBeResolved() {
        when(subscriptionRepository.findByProviderSubscriptionId("unknown"))
                .thenReturn(Optional.empty());
        when(subscriptionRepository.findFirstByUserIdAndProviderOrderByCreatedAtDesc(
                USER_ID, "polar")).thenReturn(Optional.empty());
        String body = event("subscription.active", "\"id\":\"unknown\"");

        assertThrows(IllegalStateException.class,
                () -> process(body, "evt-no-subscription"));
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    void acceptsPolarBase64WebhookSecretAndOrderPaidEvent() {
        String rawSecret = "polar-raw-webhook-secret";
        String encodedSecret = "whsec_" + Base64.getEncoder().encodeToString(
                rawSecret.getBytes(StandardCharsets.UTF_8));
        ReflectionTestUtils.setField(service, "webhookSecret", encodedSecret);
        String body = event("order.paid",
                "\"subscription_id\":\"sub-1\",\"id\":\"order-1\"");
        String timestamp = Long.toString(Instant.now().getEpochSecond());

        service.process(body, "evt-order-paid", timestamp,
                signature(body, "evt-order-paid", timestamp, rawSecret));

        assertEquals(SubscriptionStatus.PENDING_ACTIVATION, subscription.getStatus());
        verify(subscriptionRepository).save(subscription);
    }

    private void applyStatus(final String type, final String status,
                             final SubscriptionStatus expected) {
        String body = event(type, "\"id\":\"sub-1\",\"status\":\""
                + status + "\"");
        process(body, "evt-" + status);
        assertEquals(expected, subscription.getStatus());
    }

    private void process(final String body, final String eventId) {
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        service.process(body, eventId, timestamp,
                signature(body, eventId, timestamp, WEBHOOK_SECRET));
    }

    private String event(final String type, final String dataFields) {
        return "{\"type\":\"" + type + "\",\"data\":{" + dataFields
                + ",\"metadata\":{\"userId\":\"" + USER_ID + "\"}}}";
    }

    private String signature(final String body, final String eventId,
                             final String timestamp, final String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            byte[] content = (eventId + "." + timestamp + "." + body)
                    .getBytes(StandardCharsets.UTF_8);
            return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(content));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
