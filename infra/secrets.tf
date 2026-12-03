# Secret named after spring.application.name so Spring Cloud AWS resolves it automatically.
resource "aws_secretsmanager_secret" "app_db_secret" {
  name                    = var.app_name
  description             = "Database credentials for the ${var.app_name} Zero-Trust service."
  recovery_window_in_days = 0

  tags = {
    Application = var.app_name
    Environment = var.environment
    ManagedBy   = "terraform"
  }
}

resource "aws_secretsmanager_secret_version" "app_db_secret_version" {
  secret_id = aws_secretsmanager_secret.app_db_secret.id
  secret_string = jsonencode({
    "spring.datasource.username" = var.db_username
    "spring.datasource.password" = var.db_password
    "vault.db.host"              = var.db_host
    "vault.db.port"              = var.db_port
    "vault.db.name"              = var.db_name
  })
}
