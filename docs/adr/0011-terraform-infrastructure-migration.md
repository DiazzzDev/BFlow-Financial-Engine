# ADR-0011: Terraform as the infrastructure source of truth

**Status:** Accepted

## Current implementation status

The Terraform configuration has been copied to
[BFlow-Infrastructure](https://github.com/DiazzzDev/BFlow-Infrastructure),
under `stacks/ecs/production`. Its state guide still marks the ECS state as
migrating and requires import plus a no-change plan. The original path and
blueprint below record the decision at the time; the central
[state migration guide](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/terraform-state.md)
is the current procedure. Configuration consolidation does not mean ECS is
retired or state ownership has transferred.

## Context

AWS infrastructure was created through an ordered collection of Bash/AWS CLI
scripts. State was distributed across AWS, local `outputs.env`, and human
knowledge of which scripts had already run. A first deployment could take two
to four days, especially after an interrupted run or an IAM policy drift.

BFlow is pre-revenue. The migration must improve repeatability without adding
always-on infrastructure or moving credentials into source control/state.

## Decision

At the time this ADR was accepted, Terraform under `infra/terraform` became the
declarative source of truth and operators ran it directly from that directory.
That local path has since been removed. BFlow-Infrastructure now owns the
Terraform source, validation, and plan/apply workflow; the ECS application
release workflow remains here and only releases the selected image tag.

Terraform owns networking, S3 controls, ECR lifecycle, ECS cluster, IAM/OIDC,
Secrets Manager secret containers, OCR resources, the budget, and optional
RDS/Cognito/DNS-sync resources. ECS task definitions/services remain owned by
the application deploy workflow because each release selects an immutable image
tag.

The default database provider stays `supabase`; `db_provider = "rds"` is an
explicit opt-in. We deliberately omit NAT, ALB, multi-AZ RDS, Container
Insights, and automatic infrastructure apply from application deploys.

Secret values are not Terraform inputs. Terraform creates the secret
containers and grants least-privilege access; operators rotate values directly
through Secrets Manager. This prevents credentials from being persisted in a
local Terraform state file.

## Migration blueprint

The numbered steps below record the original local migration proposal. Current
source and state procedures are maintained in the linked BFlow-Infrastructure
repository; do not follow the old local `terraform.tfvars`, init, or apply
instructions in this historical ADR.

The original proposal intended to import resources without recreating them.
The active state handoff and its controls are described in the central state
migration guide linked above; its current completion status must be checked
there before any infrastructure change.

## Consequences

Infrastructure planning is dependency-aware and reviewable before any AWS
mutation. BFlow-Infrastructure validates and deploys the central stacks; state
handoff remains subject to the import and no-change plan documented there.

The trade-off is an explicit one-time import and careful state custody. The
repository no longer carries a second provisioning implementation, preventing
untracked drift and accidental policy overwrites.
