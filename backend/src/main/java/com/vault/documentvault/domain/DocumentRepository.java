package com.vault.documentvault.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for {@link Document} persistence operations.
 */
public interface DocumentRepository extends JpaRepository<Document, UUID> {

    /**
     * Returns all documents ordered newest first.
     */
    List<Document> findAllByOrderByCreatedAtDesc();
}
