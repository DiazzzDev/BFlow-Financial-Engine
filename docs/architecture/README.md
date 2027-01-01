# Backend architecture

Architecture diagrams and infrastructure documentation are maintained in
[BFlow-Infrastructure](https://github.com/DiazzzDev/BFlow-Infrastructure/tree/main/website).
The [architecture source](https://github.com/DiazzzDev/BFlow-Infrastructure/tree/main/docs/architecture)
describes service responsibilities and the infrastructure inventory.

The ECS task definition and service are released by
`.github/workflows/deploy.yml`; they are not the Terraform state boundary.
Terraform configuration is managed from
[BFlow-Infrastructure](https://github.com/DiazzzDev/BFlow-Infrastructure), under
`stacks/ecs/production`. The [state migration guide](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/terraform-state.md)
still lists the monolith state as migrating. Centralizing files alone does not
transfer state ownership or retire ECS. Do not plan or apply against a new
backend until the owner verifies the import and a no-change plan.
