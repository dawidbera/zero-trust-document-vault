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

variable "db_host" {
  description = "PostgreSQL host stored as metadata alongside database credentials."
  type        = string
  default     = "localhost"
}

variable "db_port" {
  description = "PostgreSQL port stored as metadata alongside database credentials."
  type        = number
  default     = 5432
}

variable "db_name" {
  description = "PostgreSQL database name for the Document Vault service."
  type        = string
  default     = "document_vault"
}

variable "db_username" {
  description = "PostgreSQL username injected into AWS Secrets Manager."
  type        = string
  default     = "vault_app"
}

variable "db_password" {
  description = "PostgreSQL password injected at apply time via TF_VAR_db_password or gitignored terraform.tfvars."
  type        = string
  sensitive   = true
}

