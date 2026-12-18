package org.openfilz.dms.archive;

import java.util.Objects;
import java.util.UUID;
import io.r2dbc.spi.Readable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Workspace is mandatory on every lookup. There is deliberately no unscoped document lookup or update API. */
@Repository
public class ArchiveDocumentOrigins {
    private final DatabaseClient database;
    public ArchiveDocumentOrigins(DatabaseClient database) { this.database = database; }

    public Mono<ArchiveDocumentOrigin> find(UUID workspace, UUID document) {
        return database.sql("SELECT * FROM archive_document_origin WHERE workspace_id=:workspace AND document_id=:document")
                .bind("workspace", Objects.requireNonNull(workspace)).bind("document", document)
                .map((row, metadata) -> origin(row)).one();
    }
    public Flux<ArchiveDocumentOrigin> inWorkspace(UUID workspace) {
        return database.sql("SELECT * FROM archive_document_origin WHERE workspace_id=:workspace ORDER BY created_at,document_id")
                .bind("workspace", Objects.requireNonNull(workspace)).map((row, metadata) -> origin(row)).all();
    }
    public Mono<ArchiveDocumentOrigin> bySource(UUID workspace, ArchiveDocumentKind kind, UUID source, int version) {
        return database.sql("""
                SELECT * FROM archive_document_origin WHERE workspace_id=:workspace
                    AND document_kind=:kind AND source_id=:source AND source_version=:version
                """).bind("workspace", Objects.requireNonNull(workspace)).bind("kind", kind.name())
                .bind("source", source).bind("version", version).map((row, metadata) -> origin(row)).one();
    }
    /** Caller must already have authorized the meeting and verified the source with Protokollflyt. */
    public Mono<ArchiveDocumentOrigin> recordVerifiedSource(UUID document, ArchiveAccessContext context, UUID meeting,
            ArchiveDocumentKind kind, UUID source, Integer version, String checksum) {
        Objects.requireNonNull(meeting); Objects.requireNonNull(kind);
        if (checksum == null || !checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("SHA-256 required");
        if (kind.immutableArtifact() && (source == null || version == null || version < 1)) {
            throw new IllegalArgumentException("Canonical artifact requires a stable source and positive version");
        }
        var query = database.sql("""
                INSERT INTO archive_document_origin(document_id,workspace_id,meeting_id,document_kind,
                    source_id,source_version,checksum,actor_issuer,actor_subject)
                VALUES(:document,:workspace,:meeting,:kind,:source,:version,:checksum,:issuer,:subject)
                """).bind("document", document).bind("workspace", context.workspaceId()).bind("meeting", meeting)
                .bind("kind", kind.name()).bind("checksum", checksum)
                .bind("issuer", context.actor().issuer()).bind("subject", context.actor().subject());
        query = source == null ? query.bindNull("source", UUID.class) : query.bind("source", source);
        query = version == null ? query.bindNull("version", Integer.class) : query.bind("version", version);
        return query.fetch().rowsUpdated().then(find(context.workspaceId(), document));
    }
    private static ArchiveDocumentOrigin origin(Readable row) {
        return new ArchiveDocumentOrigin(row.get("document_id",UUID.class),row.get("workspace_id",UUID.class),
                row.get("meeting_id",UUID.class),ArchiveDocumentKind.valueOf(row.get("document_kind",String.class)),
                row.get("source_id",UUID.class),row.get("source_version",Integer.class),row.get("checksum",String.class),
                row.get("actor_issuer",String.class),row.get("actor_subject",String.class),row.get("created_at",java.time.OffsetDateTime.class));
    }
}
