data "aws_caller_identity" "current" {}

data "aws_iam_policy_document" "app_assume_role" {
  statement {
    sid     = "AllowLocalWorkloadAssumeRole"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "AWS"
      identifiers = ["arn:aws:iam::${data.aws_caller_identity.current.account_id}:root"]
    }

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com", "ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "app_role" {
  name               = "${var.app_name}-app-role"
  assume_role_policy = data.aws_iam_policy_document.app_assume_role.json
  description        = "Workload identity role for ${var.app_name} with least-privilege secret access."

  tags = {
    Application = var.app_name
    Environment = var.environment
    ManagedBy   = "terraform"
  }
}

data "aws_iam_policy_document" "app_secrets_read" {
  statement {
    sid    = "AllowReadApplicationDatabaseSecret"
    effect = "Allow"
    actions = [
      "secretsmanager:GetSecretValue",
      "secretsmanager:DescribeSecret",
    ]
    # Restricted strictly to the single application secret ARN (no wildcard resource).
    resources = [aws_secretsmanager_secret.app_db_secret.arn]
  }
}

resource "aws_iam_policy" "app_secrets_policy" {
  name        = "${var.app_name}-secrets-read-policy"
  description = "Grants GetSecretValue and DescribeSecret strictly for ${var.app_name} secret."
  policy      = data.aws_iam_policy_document.app_secrets_read.json

  tags = {
    Application = var.app_name
    Environment = var.environment
    ManagedBy   = "terraform"
  }
}

resource "aws_iam_role_policy_attachment" "app_secrets_attach" {
  role       = aws_iam_role.app_role.name
  policy_arn = aws_iam_policy.app_secrets_policy.arn
}
