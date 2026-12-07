package bflow.subscription.gateway;

/** Minimal provider-neutral checkout result. */
public record GatewayCheckout(
        String checkoutUrl,
        String checkoutId,
        boolean autoRenew
) { }
