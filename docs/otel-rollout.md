# OTEL rollout runbook

## Scope

This runbook is meant for the production rollout of the ADOT Java agent for the BFlow backend running in ECS/Fargate. It is intentionally operational and does not modify domain logic.

## Preconditions

- Transaction Search in AWS X-Ray is enabled in the AWS console.
- The ECS service is healthy and the task definition is already using the standard production environment variables.
- The task role has the `bflow-otel-traces` inline policy (X-Ray write), applied through the BFlow-Infrastructure workflow after state handoff and plan review.
- The CloudWatch log group is `/ecs/bflow`.

## Enablement summary

The rollout gate is the `OTEL_ENABLED` GitHub Actions variable (`vars.OTEL_ENABLED`), which the deploy workflow uses to render the ECS task definition. When `OTEL_ENABLED=true`, the container receives:

- `JAVA_TOOL_OPTIONS=-javaagent:/opt/otel/aws-opentelemetry-agent.jar`
- `OTEL_SERVICE_NAME=bflow-backend`
- `OTEL_RESOURCE_ATTRIBUTES=deployment.environment=prod`
- `OTEL_TRACES_EXPORTER=otlp`
- `OTEL_EXPORTER_OTLP_TRACES_PROTOCOL=http/protobuf`
- `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT=https://xray.us-east-1.amazonaws.com/v1/traces`
- `OTEL_METRICS_EXPORTER=none`
- `OTEL_LOGS_EXPORTER=none`
- `OTEL_AWS_APPLICATION_SIGNALS_ENABLED=false`
- `OTEL_TRACES_SAMPLER=parentbased_traceidratio`
- `OTEL_TRACES_SAMPLER_ARG=<OTEL_SAMPLE_RATIO>`
- `OTEL_INSTRUMENTATION_COMMON_DB_STATEMENT_SANITIZER_ENABLED=true`

## Before deploy

Run these after enabling Transaction Search in the console. Retention of `/ecs/bflow` is managed by Terraform (`log_retention_days`), so it is not set here.

```bash
aws xray get-trace-segment-destination
aws xray update-indexing-rule --name Default \
  --rule '{"Probabilistic":{"DesiredSamplingPercentage":1}}'
aws logs put-retention-policy --log-group-name aws/spans --retention-in-days 7
aws logs describe-log-streams --log-group-name /ecs/bflow --order-by LastEventTime --descending --max-items 5
```

Expected preconditions:

- `aws xray get-trace-segment-destination` should report `CloudWatchLogs` after Transaction Search is enabled.
- CloudWatch log group `/ecs/bflow` should exist.
- The log stream for `/ecs/bflow` should be active before the first traces arrive.

## Deploy

The switch is the `OTEL_ENABLED` repository variable read by the GitHub Actions workflow. It is not an environment variable of your shell, and the GitHub CLI is not required.

1. In GitHub: repository Settings -> Secrets and variables -> Actions -> Variables tab. Create or edit `OTEL_ENABLED` (`true` to enable, `false` to roll back). Put it where the other variables (`S3_BUCKET`, `AWS_REGION`, ...) live: repository level or the `production` environment.
2. Optional: set `OTEL_SAMPLE_RATIO` (default `0.1`) in the same place.
3. The X-Ray policy is part of the central ECS Terraform stack. Follow the
   [state migration guide](https://github.com/DiazzzDev/BFlow-Infrastructure/blob/main/docs/migration/terraform-state.md)
   first; the stack must have an imported state and a reviewed plan before the
   owner changes the policy. Use BFlow-Infrastructure's approved plan/apply
   process; the former `infra/terraform` path is retired.
4. Roll out in this order:
   1. Deploy with `OTEL_ENABLED=false` first. This validates the image, the access log and the task definition with the agent inert.
   2. Enable Transaction Search in the console and run the commands from "Before deploy".
   3. Set `OTEL_ENABLED=true` and re-run the deploy workflow in a low-traffic window, then wait for the service to be stable.

## Post-deploy checks

```bash
aws ecs describe-services --cluster bflow-cluster --services bflow-service
aws ecs list-service-deployments --cluster bflow-cluster --service bflow-service
aws logs tail /ecs/bflow --follow
aws logs tail aws/spans --follow
```

### Look for exporter faults

```bash
aws logs tail /ecs/bflow --follow --since 30m | grep -Ei 'otel|opentelemetry|otlp|xray|401|403|timeout'
```

Look for:

- `401` or `403` from the exporter endpoint
- repeated timeouts or retries
- `xray` or `otlp` warnings in the container logs
- service restarts after the new task definition is registered

## Trace discovery

Use a request `trace_id` from `/ecs/bflow` and then search in X-Ray and CloudWatch Logs.

```bash
# Example: from the application logs or the access log JSON
aws logs tail /ecs/bflow --follow | grep 'trace_id='

# In X-Ray console: Service map -> Trace -> request trace ID
```

## Cost and impact tracking

### Before vs after

```bash
# 24h before vs 24h after, grouped by service:
aws ce get-cost-and-usage \
  --time-period Start=$(date -u -d '48 hours ago' +%F),End=$(date -u +%F) \
  --granularity DAILY \
  --metrics BlendedCost \
  --group-by Type=DIMENSION,Key=SERVICE \
  --filter '{"Not":{"Dimensions":{"Key":"RECORD_TYPE","Values":["Credit","Refund"]}}}'

aws logs describe-log-groups --log-group-name-prefix 'aws/spans'
```

Also compare:

- `AWS/ECS` CPUUtilization / MemoryUtilization for `bflow-cluster` and service `bflow-service`
- CloudWatch log volume for `/ecs/bflow` and `aws/spans`
- `storedBytes` and `IncomingBytes` for the `aws/spans` log group before and after rollout

### Commands for the comparison

```bash
# CPU and memory over the last 24h (run it before and after the change)
for M in CPUUtilization MemoryUtilization; do
  aws cloudwatch get-metric-statistics --namespace AWS/ECS --metric-name "$M" \
    --dimensions Name=ClusterName,Value=bflow-cluster Name=ServiceName,Value=bflow-service \
    --start-time "$(date -u -d '24 hours ago' +%FT%TZ)" --end-time "$(date -u +%FT%TZ)" \
    --period 3600 --statistics Average Maximum \
    --query 'sort_by(Datapoints,&Timestamp)[].[Timestamp,Average,Maximum]' --output table
done

# Bytes ingested into aws/spans per day
aws cloudwatch get-metric-statistics --namespace AWS/Logs --metric-name IncomingBytes \
  --dimensions Name=LogGroupName,Value=aws/spans \
  --start-time "$(date -u -d '7 days ago' +%F)T00:00:00Z" --end-time "$(date -u +%FT%TZ)" \
  --period 86400 --statistics Sum
```

## Gradual rollout and rollback

- Start with a low sample ratio such as `0.1`.
- Increase gradually only if the service remains healthy and the exporter is not returning `401/403/timeout` errors.
- If the app shows startup instability, exporter failures, or elevated CPU/memory pressure, roll back by setting the `OTEL_ENABLED` GitHub variable to `false` and re-running the deploy workflow.
- Keep the DNS changes in mind; ECS replacement has a brief availability gap while the new task comes up.

## Recommended monitoring checks after rollout

```bash
aws ecs describe-services --cluster bflow-cluster --services bflow-service
aws ecs describe-tasks --cluster bflow-cluster --tasks $(aws ecs list-tasks --cluster bflow-cluster --service-name bflow-service --query 'taskArns[]' --output text)
aws logs tail /ecs/bflow --follow | grep -Ei 'otel|opentelemetry|otlp|xray'
aws logs tail aws/spans --follow | head
```

## Notes

- **Temporary Trivy exception:** ADOT agent `2.31.0` bundles vulnerable Jackson
  libraries reported as `CVE-2026-89407`, `CVE-2026-89425`, `CVE-2026-91776`,
  and `CVE-2026-91777`. These CVEs are temporarily listed in `.trivyignore` so
  the image gate can pass while keeping the agent available. Trivy ignores CVE
  IDs globally, so verify each scan still attributes these findings only to
  `aws-opentelemetry-agent.jar`. Remove the exceptions and rescan when AWS
  publishes a patched agent; this exception does not remediate the vulnerable
  libraries in the current agent.
- This runbook assumes the user is already operating within the AWS account and has permission to inspect X-Ray, ECS, and CloudWatch logs.
- The CloudWatch `aws/spans` log group is the final place where traces are indexed for search and correlation.
- The actual cost impact is only known after the rollout is complete and the data has been compared to the baseline week.

## Production status and checks (2026-10-22)

- **Actual switch:** the GitHub Actions variable `OTEL_ENABLED` controls only `JAVA_TOOL_OPTIONS` in `deploy.yml`. The other `OTEL_*` values are always present in the task definition and have no effect without the agent.
- **Task revisions:** `bflow-backend:30` has the agent inactive and is the rollback point; `bflow-backend:31` has the agent active (ADOT 2.31.0-aws).
- **Quick rollback:** run `aws ecs update-service --cluster bflow-cluster --service bflow-service --task-definition bflow-backend:30`, then set `OTEL_ENABLED=false` in GitHub so the next deployment does not re-enable it.
- **Query strings:** `OTEL_INSTRUMENTATION_SANITIZATION_URL_EXPERIMENTAL_SENSITIVE_QUERY_PARAMETERS` in `deploy.yml` redacts them. This is a blocklist: add every sensitive `@RequestParam` there.
- **Measured in production with the agent:** startup 246 s (178 s before); memory about 58% (about 48% on a newly started task before); steady-state CPU about 0.8% (about 0.5% before), based on about one hour of data.
- **Traces:** Transaction Search is active with 1% indexing; `aws/spans` retains data for 7 days.
- **Verified:** SERVER and JDBC spans show SQL with `?`; `url.query` is redacted; logs and spans share the same `trace_id`; `xray:PutTraceSegments` is sufficient for the OTLP endpoint; the `Http5xx` filter counts real 500 responses; p95 works on the filter metric.
- **Exceptions:** an exception handled by `GlobalExceptionHandler` is not recorded in the span (the span remains ERROR with code 500 and no stack trace); details are in the log line with the same `trace_id`.
- **Agent notice:** `otel.instrumentation.common.db-statement-sanitizer.enabled` is deprecated and will be removed in 3.0. The replacement is `otel.instrumentation.common.db.query-sanitization.enabled`; its equivalent environment variable is unverified in 2.31.0.
- **Still to verify:** automatic log-to-trace links in CloudWatch, CPU and memory over 24 hours, CloudWatch and X-Ray cost, and whether the stopped-task rule actually triggers.
