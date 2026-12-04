package com.vault.documentvault.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload for registering a new document entry in the vault.
 */
public record CreateDocumentRequest(
        @NotBlank(message = "title must not be blank")
        @Size(max = 200, message = "title must be at most 200 characters")
        String title,

        @NotBlank(message = "classification must not be blank")
        @Size(max = 50, message = "classification must be at most 50 characters")
        String classification,

        @NotBlank(message = "contentHash must not be blank")
        @Size(max = 128, message = "contentHash must be at most 128 characters")
        String contentHash
) {
}
