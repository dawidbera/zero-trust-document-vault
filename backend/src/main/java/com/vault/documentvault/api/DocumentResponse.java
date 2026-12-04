package com.vault.documentvault.api;

import com.vault.documentvault.domain.Document;
import java.time.Instant;
import java.util.UUID;

/**
 * API representation of a persisted vault document.
 */
public record DocumentResponse(
        UUID id,
        String title,
        String classification,
        String contentHash,
        Instant createdAt
) {
    /**
     * Maps a {@link Document} entity into its external response DTO.
     */
    public static DocumentResponse from(Document document) {
        return new DocumentResponse(
                document.getId(),
                document.getTitle(),
                document.getClassification(),
                document.getContentHash(),
                document.getCreatedAt()
        );
    }
}
