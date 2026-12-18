package org.openfilz.dms.archive;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Records authorization grants, not proof that a client received every byte. No query text or tokens. */
@Service
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveAccessAudit {
    public enum Action { LIST_AUTHORIZED,READ_AUTHORIZED,DOWNLOAD_AUTHORIZED,SEARCH_AUTHORIZED }
    private final DatabaseClient database;
    public ArchiveAccessAudit(DatabaseClient database){this.database=database;}
    public Mono<Void> record(ArchiveAccessContext context,Action action,UUID document) {
        var query=database.sql("""
                INSERT INTO archive_access_audit(id,workspace_id,access_context_id,actor_issuer,actor_subject,action,document_id)
                VALUES(:id,:workspace,:context,:issuer,:subject,:action,:document)
                """).bind("id",UUID.randomUUID()).bind("workspace",context.workspaceId()).bind("context",context.contextId())
                .bind("issuer",context.actor().issuer()).bind("subject",context.actor().subject()).bind("action",action.name());
        return (document==null?query.bindNull("document",UUID.class):query.bind("document",document)).then();
    }
}
