# Backend documentation

- [Architecture](architecture/README.md): service boundaries and current infrastructure ownership.
- [API error contract](api/frontend-error-contract.md): response format shared with API clients.
- [Local setup](setup.md) and [contributing](../CONTRIBUTING.md): development workflow.
- [Polar production setup](polar-production-setup.md): webhook, secrets, products, and rollout gates.
- [OTel rollout](otel-rollout.md): ECS telemetry procedure; use only after the infrastructure state handoff is ready.
- [Security](security/user-media-moderation.md): receipt/media moderation behavior.
- [ADRs](adr/): durable product and architecture decisions. Start with the [Terraform migration](adr/0011-terraform-infrastructure-migration.md) and [MCP security boundary](adr/0010-mcp-security-boundaries.md).
- [Infrastructure repository](https://github.com/DiazzzDev/BFlow-Infrastructure): current Terraform stack location. Its [state migration guide](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/terraform-state.md) still lists ECS states as migrating.
- [Archive](archive/README.md): resolved incident notes and superseded plans/runbooks retained for history.
