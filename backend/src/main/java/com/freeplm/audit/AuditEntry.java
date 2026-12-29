package com.freeplm.audit;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

public record AuditEntry(long id, Instant occurredAt, Long actorId, String actorName, AuditAction action,
        AuditSubject subjectType, Long subjectId, String subjectLabel, JsonNode beforeData, JsonNode afterData,
        String reason) {
}
