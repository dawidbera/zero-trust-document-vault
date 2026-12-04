package com.vault.documentvault;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entrypoint for the Zero-Trust Document Vault service.
 * Database credentials are resolved at bootstrap from AWS Secrets Manager.
 */
@SpringBootApplication
public class DocumentVaultApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocumentVaultApplication.class, args);
    }
}
