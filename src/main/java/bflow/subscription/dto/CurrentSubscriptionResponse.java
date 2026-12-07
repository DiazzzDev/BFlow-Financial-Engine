package bflow.subscription.dto;

import bflow.subscription.enums.BillingPeriod;
import bflow.subscription.enums.SubscriptionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public record CurrentSubscriptionResponse(
        String planCode,
        String planName,
        SubscriptionStatus status,
        Map<String, Boolean> features,
        Map<String, Integer> limits,
        BigDecimal billingAmount,
        BillingPeriod billingPeriod,
        Instant trialEndsAt,
        Instant currentPeriodEnd,
        boolean cancelAtPeriodEnd
) {
    /** Backward-compatible constructor for callers interested only in plan access. */
    public CurrentSubscriptionResponse(
            final String planCode,
            final String planName,
            final SubscriptionStatus status,
            final Map<String, Boolean> features,
            final Map<String, Integer> limits
    ) {
        this(planCode, planName, status, features, limits,
                null, null, null, null, false);
    }
}
