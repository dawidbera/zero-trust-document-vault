output "secret_arn" {
  description = "ARN of the AWS Secrets Manager secret storing application database credentials."
  value       = aws_secretsmanager_secret.app_db_secret.arn
}

output "secret_name" {
  description = "Name of the AWS Secrets Manager secret aligned with spring.application.name."
  value       = aws_secretsmanager_secret.app_db_secret.name
}

output "iam_role_arn" {
  description = "ARN of the application workload IAM role."
  value       = aws_iam_role.app_role.arn
}

output "iam_role_name" {
  description = "Name of the application workload IAM role."
  value       = aws_iam_role.app_role.name
}

output "iam_policy_arn" {
  description = "ARN of the least-privilege IAM policy granting access to the application secret."
  value       = aws_iam_policy.app_secrets_policy.arn
}

