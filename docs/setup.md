# Local setup

Use Docker Desktop and the project's devcontainer for the supported local
environment. Open the repository in VS Code, choose **Reopen in Container**,
then start Spring Boot from the repository root:

```bash
./mvnw spring-boot:run
```

For local payment webhook development, use the selected provider's test
environment and temporary webhook tunnel. Never copy production secrets into
the local environment or print secret values while troubleshooting.

If the container has stale environment settings, rebuild it through **Dev
Containers: Rebuild Container**. For Java versions, formatting, and pull
request expectations, see [CONTRIBUTING.md](../CONTRIBUTING.md).
