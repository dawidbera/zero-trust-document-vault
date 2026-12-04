package com.vault.documentvault.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vault.documentvault.service.DocumentService;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Web slice unit tests for {@link DocumentController} and {@link GlobalExceptionHandler}.
 */
@WebMvcTest(controllers = DocumentController.class, properties = {
        "spring.config.import=",
        "spring.cloud.aws.secretsmanager.enabled=false"
})
class DocumentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private DocumentService documentService;

    @Test
    void listDocumentsReturnsPersistedRecords() throws Exception {
        UUID id = UUID.randomUUID();
        DocumentResponse doc = new DocumentResponse(
                id,
                "Zero-Trust Policy",
                "CONFIDENTIAL",
                "sha256:abc123",
                Instant.parse("2026-12-03T20:00:00Z")
        );
        when(documentService.listDocuments()).thenReturn(List.of(doc));

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id.toString()))
                .andExpect(jsonPath("$[0].title").value("Zero-Trust Policy"))
                .andExpect(jsonPath("$[0].classification").value("CONFIDENTIAL"));
    }

    @Test
    void createDocumentReturnsCreatedWithLocation() throws Exception {
        UUID id = UUID.randomUUID();
        CreateDocumentRequest request = new CreateDocumentRequest(
                "IAM Architecture Spec",
                "INTERNAL",
                "sha256:def456"
        );
        DocumentResponse created = new DocumentResponse(
                id,
                request.title(),
                request.classification(),
                request.contentHash(),
                Instant.parse("2026-12-03T20:05:00Z")
        );
        when(documentService.createDocument(any())).thenReturn(created);

        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/documents/" + id))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.title").value("IAM Architecture Spec"));
    }

    @Test
    void createDocumentRejectsBlankFieldsWithStructuredError() throws Exception {
        CreateDocumentRequest invalid = new CreateDocumentRequest("", " ", "");

        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed for document request"))
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void getMissingDocumentReturnsNotFoundErrorPayload() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(documentService.getDocument(missingId))
                .thenThrow(new NoSuchElementException("Document not found: " + missingId));

        mockMvc.perform(get("/api/documents/{id}", missingId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Document not found: " + missingId));
    }
}
