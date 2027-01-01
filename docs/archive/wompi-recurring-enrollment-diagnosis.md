# Wompi recurring enrollment and Pro activation diagnosis

> Resolved incident retained as history. Do not use this as a current runbook;
> see [Wompi integration notes](../adr/wompi-integration-notes.md) and
> [Polar production setup](../polar-production-setup.md).

## Observed result

On October 29, 2026, the customer completed Wompi's screen and Wompi showed
that the recurring subscription had been created. The local record
`ffe1bb4f-1083-4bc9-af77-aecdc7328967` remained in `PENDING_ACTIVATION` with
recurring link `914394f0-0dab-483d-bce0-e360135a7dbb`, billing day 28, and
amount USD 9.99.

CloudWatch confirms only that the link and local record were created. There is
no later approved charge event. This matches Wompi's flow: the screen confirms
that the card was enrolled for recurring charges; it does not confirm that the
first payment has been collected. Wompi documents that a recurring link enrolls
the customer for a charge each month on the configured day, and that webhooks
notify successful transactions, not card enrollment.

The configured day was the 28th, and enrollment happened after October 28.
Therefore, the first charge was expected in the next cycle, November 28. The
CloudWatch value `estaProductivo: false` also confirms that the test
application was used; it does not represent a real financial charge.

Wompi references:

- [Recurring payment links](https://docs.wompi.sv/metodos-api/crear-enlace-pago-recurrentes)
- [Webhook definition](https://docs.wompi.sv/webhook/definicion-webhook)
- [Webhook hash validation](https://docs.wompi.sv/webhook/validar-webhook)

## Root cause

Local reconciliation queried Wompi subscribers correctly, but activated the
plan only when the subscriber was `Activa` **and** `pagosRealizados >= 1`.
That second condition prevented Pro from being granted after Wompi accepted
the enrollment, because no payment exists until the next billing day.

A subscriber that had not yet appeared was also marked `EXPIRED` on the first
reconciliation cycle. The job ran every six hours. This was incompatible with
a link the customer could finish accepting later and an enrollment whose first
charge would occur the following month.

There is no evidence of a rejected webhook in the capture. The absence of a
webhook immediately after the enrollment screen is normal: Wompi sends that
POST for a successful transaction. The endpoint continues to validate the
`wompi_hash` HMAC header before accepting a payment.

## Resolution

1. A Wompi enrollment with status `Activa` now activates the BFlow subscription even when `pagosRealizados` is zero.
2. Activation stores the subscriber ID, schedules the next charge, and cancels the user's previous active plan.
3. No synthetic payment is created: a `payments` record is created only when Wompi sends an approved, signed transaction.
4. The reconciler runs every 15 minutes and keeps an incomplete enrollment for 30 days before expiring it.
5. New monthly subscriptions send Wompi a name and description generated from the plan's actual limits. They also include the image configured in `WOMPI_PRODUCT_IMAGE_URL`; if it is unset, `LOGO_URL` is reused. An image-upload failure does not block checkout creation.

## Automated validation

Tests cover that:

- an `Activa` enrollment with zero payments activates Pro;
- email comparison is case-insensitive;
- an incomplete enrollment does not expire during its first 30 days;
- a missing enrollment expires after that period;
- enrollment activation does not create a false payment;
- a previous subscription is canceled when the new one activates;
- `PRO_MONTHLY` presents its five limits and three extra capabilities in plain language;
- monthly checkout sends the description and requests the brand image.

## Post-deployment action

After deployment, the current pending record will be reconciled within the next
15-minute cycle. If Wompi returns the subscriber as `Activa`, it will become
`ACTIVE` and retain the next 28th as its charge date. If Wompi does not show it
as active, it remains pending so the enrollment can be reviewed without
prematurely revoking the link.
