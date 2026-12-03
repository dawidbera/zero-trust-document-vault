variable "aws_region" {
  description = "AWS region used by LocalStack and the application Secrets Manager client."
  type        = string
  default     = "us-east-1"
}

variable "localstack_endpoint" {
  description = "LocalStack edge endpoint URL for Secrets Manager, IAM, and STS."
  type        = string
  default     = "http://localhost:4566"
}

variable "app_name" {
  description = "Spring application name used as the Secrets Manager secret identifier."
  type        = string
  default     = "document-vault"
}

variable "environment" {
  description = "Deployment environment tag for provisioned IAM and secret resources."
  type        = string
  default     = "local"
}
