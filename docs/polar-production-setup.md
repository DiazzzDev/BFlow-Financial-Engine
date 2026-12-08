# Polar production setup

## Webhook

Register a Polar webhook endpoint with this URL after the backend release that
contains the Polar webhook controller is deployed:

```text
https://api.bflow-studio.com/webhooks/polar
```

Use the `raw` payload format and enable these events:

- `subscription.created`
- `subscription.active`
- `subscription.updated`
- `subscription.canceled`
- `subscription.uncanceled`
- `subscription.revoked`
- `subscription.past_due`
- `order.paid`
- `order.refunded`
- `refund.created`

Copy the generated webhook secret to AWS Secrets Manager as
`POLAR_WEBHOOK_SECRET`. Do not put it in GitHub variables, source files, or the
Polar dashboard URL field.

## Production configuration

Create monthly and yearly recurring USD products in Polar. Put their product
IDs and an organization access token in the production Polar secret referenced
by the GitHub Actions secret `POLAR_SECRET_ARN`. The secret JSON must contain:

```json
{
  "POLAR_ACCESS_TOKEN": "<organization access token>",
  "POLAR_WEBHOOK_SECRET": "<webhook secret>",
  "POLAR_PRODUCT_ID_PRO_MONTHLY": "<monthly product id>",
  "POLAR_PRODUCT_ID_PRO_YEARLY": "<yearly product id>"
}
```

`POLAR_ORGANIZATION_ID` is not consumed by the backend and is intentionally not
required. Use an organization access token for the production Polar account.

Set the production GitHub environment variables:

```text
PAYMENT_PROVIDER=polar
POLAR_ENV=production
```

`APP_BASE_URL` is already set to `https://www.bflow-studio.com` in the ECS task
definition. Polar remains disabled by default (`PAYMENT_PROVIDER=wompi`) until
the environment variable is changed and a backend release is deployed. The
database migration adds provider identifiers and durable webhook event
deduplication; it runs with the normal application migration process.

## Rollout

1. Deploy the backend code and migrations while keeping `PAYMENT_PROVIDER=wompi`.
2. Create the Polar webhook endpoint and save its secret in the Polar secret.
3. Configure the product IDs and access token, then set the production
   environment variables above.
4. Deploy again to start new checkouts through Polar.
5. Test a real subscription lifecycle in Polar production and confirm the
   signed webhook delivery succeeds before announcing availability.

Existing Wompi subscriptions retain their stored provider and continue to use
Wompi for cancellation. Switching the default only affects newly created
checkouts.
