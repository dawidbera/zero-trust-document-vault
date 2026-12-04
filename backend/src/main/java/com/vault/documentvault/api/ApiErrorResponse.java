package com.vault.documentvault.api;

import java.time.Instant;
import java.util.List;

/**
 * Standard JSON error payload returned by the REST API.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        List<String> details
) {
}
