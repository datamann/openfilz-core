package org.openfilz.dms.archive;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Authority-bearing source fields must never be copied out of user-supplied metadata. */
public record ArchiveDocumentOrigin(UUID documentId, UUID workspaceId, UUID meetingId,
        ArchiveDocumentKind kind, UUID sourceId, Integer sourceVersion, String checksum,
        String actorIssuer, String actorSubject, OffsetDateTime createdAt) { }
