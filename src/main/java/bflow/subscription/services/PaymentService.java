package bflow.subscription.services;

import bflow.auth.repository.RepositoryUser;
import bflow.common.i18n.MessageService;
import bflow.subscription.WompiApiClient;
import bflow.subscription.dto.CheckoutRequest;
import bflow.subscription.dto.CheckoutResponse;
import bflow.subscription.entities.Plan;
import bflow.subscription.entities.Subscription;
import bflow.subscription.enums.BillingPeriod;
import bflow.subscription.enums.SubscriptionStatus;
import bflow.subscription.repository.RepositoryPlan;
import bflow.subscription.repository.RepositorySubscription;
import bflow.subscription.gateway.GatewayCheckout;
import bflow.subscription.gateway.PolarPaymentGateway;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    /** Maximum safe day of month accepted for billing. */
    private static final int MAX_SAFE_BILLING_DAY = 28;

    /** Repository used to access plan data. */
    private final RepositoryPlan repositoryPlan;

    /** Repository used to access subscription data. */
    private final RepositorySubscription repositorySubscription;

    /** Repository used to resolve the current user entity. */
    private final RepositoryUser repositoryUser;

    /** Client used to talk to the Wompi payment API. */
    private final WompiApiClient wompiApiClient;

    /** Polar adapter; used only while the explicit feature flag is enabled. */
    private final PolarPaymentGateway polarPaymentGateway;

    @org.springframework.beans.factory.annotation.Value("${payment.provider:wompi}")
    private String paymentProvider;

    /** Service for resolving localized messages. */
    private final MessageService messageService;

    /** Builds the customer-facing plan details shown by Wompi. */
    private final PlanCheckoutPresentation planCheckoutPresentation;

    /**
     * Time zone used by Wompi for billing date calculations.
     */
    private static final ZoneId WOMPI_ZONE = ZoneId.of("America/El_Salvador");

    /**
     * Create a checkout session for a requested plan.
     *
     * @param userId the current user identifier
     * @param request the checkout request payload
     * @return a checkout response containing the subscription and URL
     */
    @Transactional
    public CheckoutResponse createCheckout(
            final UUID userId,
            final CheckoutRequest request
    ) {
        log.info(
                "createCheckout solicitado: userId={}, planId={}",
                userId,
                request.planId()
        );

        Plan plan = repositoryPlan.findById(request.planId())
                .orElseThrow(() -> new EntityNotFoundException(
                        messageService.get("subscription.plan.notFound")
                ));

        if (repositorySubscription.existsByUserIdAndPlanIdAndStatusIn(
                userId,
                plan.getId(),
                List.of(
                        SubscriptionStatus.PENDING_ACTIVATION,
                        SubscriptionStatus.ACTIVE,
                        SubscriptionStatus.PAST_DUE
                ))) {
            throw new IllegalStateException(
                    messageService.get(
                            "subscription.alreadyActiveOrPending"
                    )
            );
        }

        Subscription subscription = new Subscription();
        var user = repositoryUser.getReferenceById(userId);
        subscription.setUser(user);
        subscription.setPlan(plan);
        subscription.setStatus(SubscriptionStatus.PENDING_ACTIVATION);
        subscription.setBillingAmount(plan.getPrice());
        subscription.setStartsAt(Instant.now());

        if ("polar".equalsIgnoreCase(paymentProvider)) {
            GatewayCheckout checkout = polarPaymentGateway.createCheckout(user, plan);
            subscription.setProvider("polar");
            subscription.setAutoRenew(checkout.autoRenew());
            subscription.setCheckoutReference(checkout.checkoutId());
            subscription.setCheckoutUrl(checkout.checkoutUrl());
        } else if (plan.getBillingPeriod() == BillingPeriod.YEARLY) {
            String checkoutReference = UUID.randomUUID().toString();
            var link = wompiApiClient.createPaymentLink(
                    checkoutReference,
                    plan.getPrice(),
                    planCheckoutPresentation.serviceName(plan)
            );

            subscription.setAutoRenew(false);
            subscription.setCheckoutReference(checkoutReference);
            subscription.setProviderLinkId(String.valueOf(link.idEnlace()));
            subscription.setCheckoutUrl(link.urlEnlace());
        } else {
            int diaDePago = clampDiaDePago(
                    LocalDate.now(WOMPI_ZONE).getDayOfMonth()
            );
            var link = wompiApiClient.createRecurringLink(
                    diaDePago,
                    planCheckoutPresentation.serviceName(plan),
                    plan.getPrice(),
                    planCheckoutPresentation.description(plan)
            );
            wompiApiClient.attachRecurringLinkImage(link.id());

            subscription.setAutoRenew(true);
            subscription.setBillingDay(diaDePago);
            subscription.setProviderLinkId(link.id());
            subscription.setCheckoutUrl(link.urlCortaSuscribirse());
        }

        try {
            repositorySubscription.saveAndFlush(subscription);
        } catch (DataIntegrityViolationException e) {
            throw new IllegalStateException(
                    messageService.get(
                            "subscription.alreadyActiveOrPending"
                    ),
                    e
            );
        }

        log.info(
                "Subscription {} creada en PENDING_ACTIVATION para userId={}, "
                        + "planId={}, providerLinkId={}",
                subscription.getId(),
                userId,
                plan.getId(),
                subscription.getProviderLinkId()
        );

        return new CheckoutResponse(
                subscription.getId(),
                subscription.getCheckoutUrl()
        );
    }

    /**
     * Get or create the pending annual checkout used by renewal reminders.
     * A pending checkout has its own Wompi reference and is distinct from the
     * single-use URL stored on the currently active annual subscription.
     *
     * @param userId the current user identifier
     * @param planId the annual plan identifier
     * @return a fresh pending checkout URL
     */
    @Transactional
    public CheckoutResponse createRenewalCheckout(
            final UUID userId,
            final UUID planId
    ) {
        Plan plan = repositoryPlan.findById(planId)
                .orElseThrow(() -> new EntityNotFoundException(
                        messageService.get("subscription.plan.notFound")
                ));
        if (plan.getBillingPeriod() != BillingPeriod.YEARLY) {
            throw new IllegalArgumentException(
                    "Renewal checkouts are only supported for annual plans"
            );
        }

        return repositorySubscription
                .findFirstByUserIdAndPlanIdAndStatusOrderByCreatedAtDesc(
                        userId, planId, SubscriptionStatus.PENDING_ACTIVATION)
                .filter(pending -> pending.getCheckoutReference() != null
                        && pending.getCheckoutUrl() != null)
                .map(pending -> new CheckoutResponse(
                        pending.getId(), pending.getCheckoutUrl()))
                .orElseGet(() -> createCheckout(userId,
                        new CheckoutRequest(planId)));
    }

    /**
     * Clamp the billing day to a safe value accepted by the provider.
     *
     * @param day the requested day of month
     * @return a safe billing day
     */
    private int clampDiaDePago(final int day) {
        return Math.min(day, MAX_SAFE_BILLING_DAY);
    }
}
