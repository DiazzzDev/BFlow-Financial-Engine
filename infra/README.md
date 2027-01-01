# Infrastructure ownership

The application and ECS release workflow remain in this repository. Terraform
source is centralized in
[BFlow-Infrastructure](https://github.com/DiazzzDev/BFlow-Infrastructure), at
`stacks/ecs/production`; MCP's ECS stack is maintained separately at
`stacks/ecs/mcp/production`.

The central [state migration guide](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/terraform-state.md)
lists the monolith and MCP ECS states as migrating. It requires state import,
source/destination comparison, and a plan with no unintended changes before
the central stack is treated as the active state owner. Removing or moving
Terraform files does not change the resources in AWS or prove that the state
handoff completed.

The application CI and `.github/workflows/deploy.yml` remain app-owned. They
do not run Terraform. Formatting, validation, security scanning, and
infrastructure plan/apply run from BFlow-Infrastructure; see its
[infrastructure validation workflow](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/.github/workflows/infrastructure-validation.yml)
and [monolith stack](https://github.com/DiazzzDev/BFlow-Infrastructure/tree/main/stacks/ecs/production).

Use the central repository's [rollback procedure](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/rollback-procedure.md)
for state or infrastructure recovery. Keep the previous state backup intact
until the owner confirms the migration and one active backend per stack.
