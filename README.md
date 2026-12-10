# BFlow Financial Engine

![GitHub stars](https://img.shields.io/github/stars/DiazzzDev/BFlow-Backend-Open-Source?style=social)
![GitHub forks](https://img.shields.io/github/forks/DiazzzDev/BFlow-Backend-Open-Source?style=social)
![GitHub license](https://img.shields.io/github/license/DiazzzDev/BFlow-Backend-Open-Source)
![CI](https://github.com/DiazzzDev/BFlow-Backend-Open-Source/actions/workflows/ci.yml/badge.svg)
![contributors](https://img.shields.io/github/contributors/DiazzzDev/BFlow-Backend-Open-Source)


BFlow is a multi-wallet financial control system designed to help individuals and small groups understand, organize and master how their money actually moves.

## The Problem It Solves

- Lack of visibility across multiple wallets and payment sources.
- No clear understanding of remaining budget mid-week.
- No structured way to manage shared savings (e.g., group trips).
- Difficulty identifying spending patterns.
- Distrust in financial apps that request banking credentials unnecessarily.

BFlow focuses on intentional financial tracking without requiring bank integrations.

## Architecture overview

Current Stack

- Spring Boot
- PostgreSQL
- AWS Services
- Docker

The architecture overview separates application services, the receipt OCR flow (S3 + SQS + Textract), and the GitHub Actions deployment / Cloudflare DNS update process. It distinguishes Terraform resources from optional or externally managed services and adapts to narrow screens.

- [Open the interactive architecture diagram](docs/architecture/index.html).
- [Read the service responsibilities and IaC inventory](docs/architecture/README.md).


## Vision

BFlow aims to evolve into a collaborative financial platform focused on budgeting, shared wallets and financial insights.

The vision is to evolve into:
- A multi-wallet budgeting system
- Shared wallets with role-based access
- Monthly financial summaries
- Advanced filtering and spending analytics
- Recurring income automation (e.g., salary simulation via cron jobs)
- Clean, enterprise-grade backend architecture
- Long-term goal: validate the domain and evolve the platform through community feedback.

BFlow is an open-source financial engine intended to explore modern cloud-native architecture and financial domain modeling.

## Current Status

MVP in active development.

Implemented:
- Multi-wallet support
- Expense registration
- Basic transactional consistency
- Budget rules engine
- Payment integration via Wompi
- OpenTelemetry integration
- Shared wallet roles
- Receipts OCR

Roadmap:
- Email read integration

## Non-Goals (MVP Phase)

- No direct bank integrations
- No AI-based financial predictions (yet)
- No premature microservices architecture

The MVP focuses strictly on correctness, security, and domain integrity.

## API Documentation

Once the application is running you can have Swagger UI available at:

```text
https://api.bflow-studio.com/swagger-ui/index.html
```

## Polar subscriptions

Wompi remains the default provider. To test Polar in its isolated sandbox, set
`PAYMENT_PROVIDER=polar`, `POLAR_ENV=sandbox`, `POLAR_ACCESS_TOKEN`,
`POLAR_ORGANIZATION_ID`, `POLAR_WEBHOOK_SECRET`,
`POLAR_PRODUCT_ID_PRO_MONTHLY`, `POLAR_PRODUCT_ID_PRO_YEARLY`, and
`APP_BASE_URL`. Do not commit those values.

Create two recurring USD products in the Polar dashboard (monthly and yearly),
each with a 7-day trial, then put their product IDs in the environment. Register
the public `POST https://<api-host>/webhooks/polar` endpoint for
`subscription.created`, `subscription.active`, `subscription.updated`,
`subscription.canceled`, `subscription.revoked`, `subscription.past_due`,
`order.paid`, and `order.refunded`. A tunnel such as ngrok is required for local
webhook tests. Test checkout with Polar sandbox and Stripe test cards before
using production. Roll back new checkouts immediately by restoring
`PAYMENT_PROVIDER=wompi`; existing Wompi subscriptions are unchanged.

## Why BFlow Exists

BFlow was born from a real and daily problem: financial disorder.

Managing money across multiple wallets, cards, cash, and shared funds becomes chaotic very quickly.
Small daily expenses silently destroy weekly budgets, and by mid-week it’s unclear how much money is actually available.

Many people — especially students — try to solve this with:
- Custom Excel sheets
- Notes
- Or nothing at all

Existing apps often require bank credentials, feel intrusive, or are not designed for flexible multi-wallet and shared budgeting scenarios.

BFlow aims to provide clarity without complexity.
