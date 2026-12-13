# Keep the monolith's Fargate task off from midnight to 08:00 El Salvador time.
# The task definition remains registered; Scheduler only changes desired count.

locals {
  backend_ecs_service_arn = "arn:aws:ecs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:service/${var.ecs_cluster_name}/${var.ecs_service_name}"
}

data "aws_iam_policy_document" "ecs_off_hours_scheduler_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["scheduler.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "ecs_off_hours_scheduler" {
  count              = var.ecs_off_hours_enabled ? 1 : 0
  name               = "${var.ecs_service_name}-off-hours-scheduler-role"
  assume_role_policy = data.aws_iam_policy_document.ecs_off_hours_scheduler_trust.json
}

resource "aws_iam_role_policy" "ecs_off_hours_scheduler" {
  count = var.ecs_off_hours_enabled ? 1 : 0
  name  = "${var.ecs_service_name}-off-hours-update-service"
  role  = aws_iam_role.ecs_off_hours_scheduler[0].id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid      = "SetBackendServiceDesiredCount"
      Effect   = "Allow"
      Action   = "ecs:UpdateService"
      Resource = local.backend_ecs_service_arn
    }]
  })
}

resource "aws_scheduler_schedule" "ecs_off_hours_stop" {
  count                        = var.ecs_off_hours_enabled ? 1 : 0
  name                         = "${var.ecs_service_name}-off-hours-stop"
  description                  = "Set ${var.ecs_service_name} desired count to zero every day at midnight."
  schedule_expression          = "cron(0 0 * * ? *)"
  schedule_expression_timezone = "America/El_Salvador"

  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = "arn:aws:scheduler:::aws-sdk:ecs:updateService"
    role_arn = aws_iam_role.ecs_off_hours_scheduler[0].arn
    input = jsonencode({
      Cluster      = var.ecs_cluster_name
      Service      = var.ecs_service_name
      DesiredCount = 0
    })
  }
}

resource "aws_scheduler_schedule" "ecs_off_hours_start" {
  count                        = var.ecs_off_hours_enabled ? 1 : 0
  name                         = "${var.ecs_service_name}-off-hours-start"
  description                  = "Set ${var.ecs_service_name} desired count to one every day at 08:00."
  schedule_expression          = "cron(0 8 * * ? *)"
  schedule_expression_timezone = "America/El_Salvador"

  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = "arn:aws:scheduler:::aws-sdk:ecs:updateService"
    role_arn = aws_iam_role.ecs_off_hours_scheduler[0].arn
    input = jsonencode({
      Cluster      = var.ecs_cluster_name
      Service      = var.ecs_service_name
      DesiredCount = 1
    })
  }
}
