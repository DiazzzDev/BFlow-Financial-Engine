package bflow.subscription.gateway;

import bflow.auth.entities.User;
import bflow.subscription.entities.Plan;
import bflow.subscription.entities.Subscription;

/** Provider boundary used by the subscription workflow. */
public interface PaymentGateway {
    String provider();

    GatewayCheckout createCheckout(User user, Plan plan);

    void cancel(Subscription subscription);
}
