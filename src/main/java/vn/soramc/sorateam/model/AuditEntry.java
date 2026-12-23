package vn.soramc.sorateam.model;

import java.util.UUID;

public record AuditEntry(
        long id,
        UUID teamId,
        String category, // "BANK" hoặc "VAULT"
        String actorName,
        String action,
        String detail,
        long timestamp
) {}
