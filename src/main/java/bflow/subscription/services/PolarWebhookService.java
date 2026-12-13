package bflow.subscription.services;

import bflow.auth.entities.User;
import bflow.auth.repository.RepositoryUser;
import bflow.subscription.entities.Subscription;
import bflow.subscription.enums.SubscriptionStatus;
import bflow.subscription.repository.RepositoryProcessedPaymentEvent;
import bflow.subscription.repository.RepositorySubscription;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/** Verifies and applies Polar's raw webhook events. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolarWebhookService {
    private static final long MAX_SIGNATURE_AGE_SECONDS = 300;
    private static final String STATUS_FIELD = "status";
    private static final String TRIALING_STATUS = "trialing";
    private final ObjectMapper objectMapper;
    private final RepositoryProcessedPaymentEvent eventRepository;
    private final RepositorySubscription subscriptionRepository;
    private final RepositoryUser userRepository;

    @Value("${polar.webhook-secret:}")
    private String webhookSecret;

    @Transactional
    public void process(final String rawBody, final String eventId,
                        final String timestamp, final String signature) {
        verify(rawBody, eventId, timestamp, signature);
        JsonNode payload = parse(rawBody);
        String type = eventType(payload);
        if (!recordEventIfNew(eventId, type)) {
            return;
        }

        JsonNode data = payload.path("data");
        User user = requireUser(data);
        Subscription subscription = requireSubscription(data, user);
        Instant eventAt = instant(data.path("modified_at"),
                instant(payload.path("timestamp"), Instant.now()));
        if (isOutOfOrder(subscription, eventAt, eventId, type, user)) {
            return;
        }
        if (shouldDeactivateFreeSubscription(subscription, data, type)) {
            deactivateFreeSubscription(user, subscription, eventAt);
        }
        apply(subscription, data, type, eventAt);
        subscriptionRepository.save(subscription);
        log.info("Polar webhook applied: eventId={}, type={}, userId={}",
                eventId, type, user.getId());
    }

    private String eventType(final JsonNode payload) {
        String type = payload.path("type").asText();
        if (type.isBlank()) {
            throw new IllegalArgumentException("Polar webhook type is required");
        }
        return type;
    }

    private boolean recordEventIfNew(final String eventId, final String type) {
        if (eventRepository.recordIfNew(eventId, type) == 0) {
            log.info("Polar webhook duplicate discarded: eventId={}, type={}",
                    eventId, type);
            return false;
        }
        return true;
    }

    private User requireUser(final JsonNode data) {
        User user = resolveUser(data);
        if (user == null) {
            throw new IllegalStateException(
                    "Polar webhook user could not be resolved"
            );
        }
        return user;
    }

    private Subscription requireSubscription(
            final JsonNode data,
            final User user
    ) {
        Subscription subscription = resolveSubscription(data, user);
        if (subscription == null) {
            throw new IllegalStateException(
                    "Polar webhook subscription could not be resolved"
            );
        }
        return subscription;
    }

    private boolean isOutOfOrder(
            final Subscription subscription,
            final Instant eventAt,
            final String eventId,
            final String type,
            final User user
    ) {
        if (subscription.getProviderEventAt() == null
                || !subscription.getProviderEventAt().isAfter(eventAt)) {
            return false;
        }
        log.info("Polar webhook out of order discarded: eventId={}, type={}, "
                + "userId={}", eventId, type, user.getId());
        return true;
    }

    private boolean shouldDeactivateFreeSubscription(
            final Subscription subscription,
            final JsonNode data,
            final String type
    ) {
        return !"FREE".equalsIgnoreCase(subscription.getPlan().getCode())
                && isActivationEvent(type, data);
    }

    private boolean isActivationEvent(
            final String type,
            final JsonNode data
    ) {
        String status = data.path(STATUS_FIELD).asText();
        return "subscription.active".equals(type)
                || "active".equals(status)
                || TRIALING_STATUS.equals(status);
    }

    /** Free bootstrap plans must be replaced before a paid trial becomes active. */
    private void deactivateFreeSubscription(final User user,
                                            final Subscription incoming,
                                            final Instant eventAt) {
        subscriptionRepository.findByUserIdAndStatus(user.getId(),
                        SubscriptionStatus.ACTIVE)
                .filter(current -> !current.getId().equals(incoming.getId()))
                .filter(current -> "FREE".equalsIgnoreCase(
                        current.getPlan().getCode()))
                .ifPresent(current -> {
                    current.setStatus(SubscriptionStatus.CANCELED);
                    current.setCanceledAt(eventAt);
                    current.setAutoRenew(false);
                    current.setEndsAt(eventAt);
                    current.setNextBillingAt(null);
                    subscriptionRepository.saveAndFlush(current);
                    log.info("Free subscription {} replaced by Polar trial {}",
                            current.getId(), incoming.getId());
                });
    }

    private User resolveUser(final JsonNode data) {
        String id = data.path("metadata").path("userId").asText();
        if (!id.isBlank()) {
            try {
                return userRepository.findById(UUID.fromString(id)).orElse(null);
            } catch (IllegalArgumentException ignored) {
                log.warn("Polar webhook contains malformed metadata.userId");
            }
        }
        String email = data.path("customer_email").asText();
        return email.isBlank() ? null : userRepository.findByEmail(email).orElse(null);
    }

    private Subscription resolveSubscription(final JsonNode data, final User user) {
        // Order and refund payloads have their own `id`; use the associated
        // subscription id when Polar supplies one.
        String providerSubscriptionId = text(data, "subscription_id",
                data.path("id").asText());
        if (!providerSubscriptionId.isBlank()) {
            var known = subscriptionRepository
                    .findByProviderSubscriptionId(providerSubscriptionId);
            if (known.isPresent()) {
                return known.get();
            }
        }
        String checkoutId = data.path("checkout_id").asText();
        if (!checkoutId.isBlank()) {
            var pending = subscriptionRepository
                    .findByCheckoutReferenceAndStatus(checkoutId,
                            SubscriptionStatus.PENDING_ACTIVATION);
            if (pending.isPresent()) {
                return pending.get();
            }
        }
        return subscriptionRepository.findFirstByUserIdAndProviderOrderByCreatedAtDesc(
                user.getId(), "polar").orElse(null);
    }

    private void apply(final Subscription subscription, final JsonNode data,
                       final String type, final Instant eventAt) {
        if ("order.paid".equals(type)) {
            return;
        }
        if (isRevocationEvent(type)) {
            revoke(subscription, eventAt);
            return;
        }
        applyProviderState(subscription, data, eventAt);
        applySubscriptionStatus(subscription, data, type, eventAt);
    }

    private boolean isRevocationEvent(final String type) {
        return "order.refunded".equals(type) || "refund.created".equals(type)
                || "subscription.revoked".equals(type);
    }

    private void revoke(
            final Subscription subscription,
            final Instant eventAt
    ) {
        subscription.setStatus(SubscriptionStatus.CANCELED);
        subscription.setEndsAt(eventAt);
        subscription.setAutoRenew(false);
        subscription.setProviderEventAt(eventAt);
    }

    private void applyProviderState(
            final Subscription subscription,
            final JsonNode data,
            final Instant eventAt
    ) {
        subscription.setProvider("polar");
        subscription.setProviderSubscriptionId(text(data, "id",
                subscription.getProviderSubscriptionId()));
        subscription.setProviderCustomerId(text(data, "customer_id",
                subscription.getProviderCustomerId()));
        subscription.setProviderProductId(text(data, "product_id",
                subscription.getProviderProductId()));
        Instant trialEndsAt = instant(data.path("trial_end"),
                subscription.getTrialEndsAt());
        Instant currentPeriodEnd = instant(data.path("current_period_end"),
                subscription.getCurrentPeriodEnd());
        subscription.setTrialEndsAt(trialEndsAt);
        subscription.setCurrentPeriodEnd(currentPeriodEnd);
        subscription.setNextBillingAt(TRIALING_STATUS.equals(
                data.path(STATUS_FIELD).asText()) && trialEndsAt != null
                ? trialEndsAt : currentPeriodEnd);
        subscription.setCancelAtPeriodEnd(data.path("cancel_at_period_end")
                .asBoolean(subscription.isCancelAtPeriodEnd()));
        subscription.setProviderEventAt(eventAt);
    }

    private void applySubscriptionStatus(
            final Subscription subscription,
            final JsonNode data,
            final String type,
            final Instant eventAt
    ) {
        String status = data.path(STATUS_FIELD).asText();
        if ("subscription.past_due".equals(type) || "past_due".equals(status)
                || "unpaid".equals(status)) {
            subscription.setStatus(SubscriptionStatus.PAST_DUE);
            return;
        }
        if ("subscription.canceled".equals(type) || "canceled".equals(status)) {
            cancelAtPeriodEndOrNow(subscription, data, eventAt);
            return;
        }
        if ("incomplete_expired".equals(status)) {
            subscription.setStatus(SubscriptionStatus.EXPIRED);
            subscription.setAutoRenew(false);
            return;
        }
        if ("incomplete".equals(status)) {
            subscription.setStatus(SubscriptionStatus.PENDING_ACTIVATION);
            return;
        }
        if ("subscription.uncanceled".equals(type)) {
            subscription.setCanceledAt(null);
            subscription.setEndsAt(null);
            subscription.setCancelAtPeriodEnd(false);
            subscription.setAutoRenew(true);
            subscription.setStatus(SubscriptionStatus.ACTIVE);
            return;
        }
        if ("subscription.active".equals(type) || "active".equals(status)
                || TRIALING_STATUS.equals(status)) {
            subscription.setStatus(SubscriptionStatus.ACTIVE);
            subscription.setAutoRenew(!subscription.isCancelAtPeriodEnd());
        }
    }

    private void cancelAtPeriodEndOrNow(
            final Subscription subscription,
            final JsonNode data,
            final Instant eventAt
    ) {
        subscription.setCanceledAt(eventAt);
        subscription.setAutoRenew(false);
        Instant endsAt = instant(data.path("ends_at"),
                subscription.getCurrentPeriodEnd());
        subscription.setEndsAt(endsAt);
        if (endsAt != null && endsAt.isAfter(Instant.now())) {
            subscription.setStatus(SubscriptionStatus.ACTIVE);
        } else {
            subscription.setStatus(SubscriptionStatus.CANCELED);
        }
    }

    private void verify(final String body, final String eventId,
                        final String timestamp, final String signature) {
        if (webhookSecret.isBlank() || eventId == null || timestamp == null
                || signature == null) {
            throw new SecurityException("Invalid Polar webhook signature");
        }
        long sentAt;
        try {
            sentAt = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw new SecurityException("Invalid Polar webhook timestamp");
        }
        if (Math.abs(Instant.now().getEpochSecond() - sentAt)
                > MAX_SIGNATURE_AGE_SECONDS) {
            throw new SecurityException("Expired Polar webhook signature");
        }
        try {
            byte[] signedContent = (eventId + "." + timestamp + "." + body)
                    .getBytes(StandardCharsets.UTF_8);
            for (byte[] key : secretKeys(webhookSecret)) {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(key, "HmacSHA256"));
                byte[] expected = mac.doFinal(signedContent);
                for (String value : signature.split(" ")) {
                    if (!value.startsWith("v1,")) {
                        continue;
                    }
                    byte[] candidate = Base64.getDecoder()
                            .decode(value.substring(3));
                    if (MessageDigest.isEqual(expected, candidate)) {
                        return;
                    }
                }
            }
        } catch (Exception e) {
            throw new SecurityException("Invalid Polar webhook signature");
        }
        throw new SecurityException("Invalid Polar webhook signature");
    }

    private java.util.List<byte[]> secretKeys(final String secret) {
        java.util.List<byte[]> keys = new java.util.ArrayList<>();
        keys.add(secret.getBytes(StandardCharsets.UTF_8));
        String value = secret.replaceFirst("^(whsec_|polar_whs_)", "");
        try {
            byte[] decoded = Base64.getDecoder().decode(value);
            if (!MessageDigest.isEqual(decoded, keys.getFirst())) {
                keys.add(decoded);
            }
        } catch (IllegalArgumentException ignored) {
            // Older Polar secrets are opaque tokens rather than base64 keys.
        }
        return keys;
    }

    private JsonNode parse(final String rawBody) {
        try {
            return objectMapper.readTree(rawBody);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid Polar webhook payload", e);
        }
    }

    private Instant instant(final JsonNode value, final Instant fallback) {
        try {
            return value.isMissingNode() || value.isNull() ? fallback
                    : Instant.parse(value.asText());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private String text(final JsonNode data, final String field,
                        final String fallback) {
        String value = data.path(field).asText();
        return value.isBlank() ? fallback : value;
    }
}
