output "secret_arn" {
  description = "ARN of the AWS Secrets Manager secret storing application database credentials."
  value       = aws_secretsmanager_secret.app_db_secret.arn
}

output "secret_name" {
  description = "Name of the AWS Secrets Manager secret aligned with spring.application.name."
  value       = aws_secretsmanager_secret.app_db_secret.name
}
