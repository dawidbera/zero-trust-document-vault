package com.vault.documentvault.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vault.documentvault.api.CreateDocumentRequest;
import com.vault.documentvault.api.DocumentResponse;
import com.vault.documentvault.domain.DocumentRepository;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

/**
 * JPA slice tests for {@link DocumentService} and {@link DocumentRepository}.
 */
@DataJpaTest(properties = {
        "spring.config.import=",
        "spring.cloud.aws.secretsmanager.enabled=false"
})
@Import(DocumentService.class)
class DocumentServiceTest {

    @Autowired
    private DocumentService documentService;

    @Test
    void createsReadsAndListsDocuments() {
        DocumentResponse first = documentService.createDocument(
                new CreateDocumentRequest("  First Doc  ", " PUBLIC ", " sha256:111 ")
        );
        DocumentResponse second = documentService.createDocument(
                new CreateDocumentRequest("Second Doc", "CONFIDENTIAL", "sha256:222")
        );

        assertThat(first.id()).isNotNull();
        assertThat(first.title()).isEqualTo("First Doc");
        assertThat(first.classification()).isEqualTo("PUBLIC");
        assertThat(first.contentHash()).isEqualTo("sha256:111");
        assertThat(first.createdAt()).isNotNull();

        DocumentResponse loaded = documentService.getDocument(first.id());
        assertThat(loaded).isEqualTo(first);

        List<DocumentResponse> all = documentService.listDocuments();
        assertThat(all).hasSize(2);
        assertThat(all).extracting(DocumentResponse::id).containsExactlyInAnyOrder(first.id(), second.id());
    }

    @Test
    void getDocumentThrowsWhenMissing() {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> documentService.getDocument(missing))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining(missing.toString());
    }
}
