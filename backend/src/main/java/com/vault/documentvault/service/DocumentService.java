package com.vault.documentvault.service;

import com.vault.documentvault.api.CreateDocumentRequest;
import com.vault.documentvault.api.DocumentResponse;
import com.vault.documentvault.domain.Document;
import com.vault.documentvault.domain.DocumentRepository;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service encapsulating Document Vault CRUD operations.
 */
@Service
public class DocumentService {

    private final DocumentRepository documentRepository;

    public DocumentService(DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    /**
     * Lists all documents ordered by creation timestamp descending.
     */
    @Transactional(readOnly = true)
    public List<DocumentResponse> listDocuments() {
        return documentRepository.findAllByOrderByCreatedAtDesc()
                .stream()
                .map(DocumentResponse::from)
                .toList();
    }

    /**
     * Retrieves a single document by UUID or throws {@link NoSuchElementException}.
     */
    @Transactional(readOnly = true)
    public DocumentResponse getDocument(UUID id) {
        Document document = documentRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Document not found: " + id));
        return DocumentResponse.from(document);
    }

    /**
     * Persists a new document metadata record and returns the saved representation.
     */
    @Transactional
    public DocumentResponse createDocument(CreateDocumentRequest request) {
        Document saved = documentRepository.save(
                new Document(request.title().trim(), request.classification().trim(), request.contentHash().trim())
        );
        return DocumentResponse.from(saved);
    }
}
