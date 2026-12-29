package com.freeplm.audit;

import java.time.Instant;

/** 查詢條件，皆可省略。from 含當下，to 不含。 */
public record AuditFilter(Long actorId, String actor, AuditSubject subjectType, Long subjectId, String subject, AuditAction action,
        Instant from, Instant to) {

    public AuditFilter {
        actor = blankToNull(actor);
        subject = blankToNull(subject);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    static AuditFilter ofSubject(AuditSubject type, long id) {
        return new AuditFilter(null, null, type, id, null, null, null, null);
    }
}
