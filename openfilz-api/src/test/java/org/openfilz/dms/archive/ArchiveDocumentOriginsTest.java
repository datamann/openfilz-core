package org.openfilz.dms.archive;

import java.util.UUID;
import java.util.Set;
import java.sql.DriverManager;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.security.OidcActor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.dao.DataIntegrityViolationException;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class ArchiveDocumentOriginsTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18.6-trixie");
    static ArchiveDocumentOrigins origins;
    static void sql(String text) throws Exception {
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var statement=connection.createStatement()) { statement.execute(text); }
    }
    @BeforeAll static void schema() throws Exception {
        sql("CREATE TABLE documents(id uuid PRIMARY KEY,metadata jsonb DEFAULT '{}'::jsonb)");
        try (var input = new ClassPathResource("db/migration/V1_202612180900__archive_document_origins.sql").getInputStream()) {
            sql(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
        var factory=ConnectionFactories.get(ConnectionFactoryOptions.builder().option(DRIVER,"postgresql")
                .option(HOST,postgres.getHost()).option(PORT,postgres.getFirstMappedPort()).option(USER,postgres.getUsername())
                .option(PASSWORD,postgres.getPassword()).option(DATABASE,postgres.getDatabaseName()).build());
        origins=new ArchiveDocumentOrigins(DatabaseClient.create(factory));
    }
    @BeforeEach void clear() throws Exception { sql("TRUNCATE archive_document_origin,documents"); }
    ArchiveAccessContext context(UUID workspace) {
        return new ArchiveAccessContext(new OidcActor("https://issuer.example.test","account"),workspace,UUID.randomUUID(),Set.of("READER"));
    }
    UUID document() throws Exception {
        UUID id=UUID.randomUUID(); sql("INSERT INTO documents(id) VALUES('"+id+"')"); return id;
    }
    @Test void lookupsRequireTheOwningWorkspaceEvenWithKnownDocumentAndSourceIds() throws Exception {
        UUID workspace=UUID.randomUUID(), other=UUID.randomUUID(), source=UUID.randomUUID(), meeting=UUID.randomUUID();
        UUID document=document();
        var origin=origins.recordVerifiedSource(document,context(workspace),meeting,ArchiveDocumentKind.APPROVED_PROTOCOL,
                source,1,"a".repeat(64)).block();
        assertThat(origin.workspaceId()).isEqualTo(workspace);
        assertThat(origins.find(other,document).block()).isNull();
        assertThat(origins.bySource(other,ArchiveDocumentKind.APPROVED_PROTOCOL,source,1).block()).isNull();
        assertThat(origins.inWorkspace(other).collectList().block()).isEmpty();
        assertThat(origins.find(workspace,document).block()).isEqualTo(origin);
    }
    @Test void provenanceCannotBeReassignedOrDeletedOrForgedThroughMetadata() throws Exception {
        UUID workspace=UUID.randomUUID(), document=document(), other=UUID.randomUUID();
        origins.recordVerifiedSource(document,context(workspace),UUID.randomUUID(),ArchiveDocumentKind.MEETING_ATTACHMENT,
                null,null,"b".repeat(64)).block();
        sql("UPDATE documents SET metadata='{\"workspace_id\":\""+other+"\"}' WHERE id='"+document+"'");
        assertThat(origins.find(workspace,document).block().workspaceId()).isEqualTo(workspace);
        assertThatThrownBy(() -> sql("UPDATE archive_document_origin SET workspace_id='"+other+"' WHERE document_id='"+document+"'"))
                .isInstanceOf(java.sql.SQLException.class);
        assertThatThrownBy(() -> sql("DELETE FROM archive_document_origin WHERE document_id='"+document+"'"))
                .isInstanceOf(java.sql.SQLException.class);
        assertThat(origins.find(workspace,document).block()).isNotNull();
    }
    @Test void duplicateCanonicalSourceIsRejectedWithinAWorkspace() throws Exception {
        UUID workspace=UUID.randomUUID(), meeting=UUID.randomUUID(), source=UUID.randomUUID();
        origins.recordVerifiedSource(document(),context(workspace),meeting,ArchiveDocumentKind.APPROVED_PROTOCOL,
                source,1,"c".repeat(64)).block();
        UUID duplicate=document();
        assertThatThrownBy(() -> origins.recordVerifiedSource(duplicate,context(workspace),meeting,
                ArchiveDocumentKind.APPROVED_PROTOCOL,source,1,"c".repeat(64)).block())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(origins.inWorkspace(workspace).collectList().block()).hasSize(1);
    }
    @Test void missingArtifactIdentityAndInvalidChecksumAreRejectedBeforeWriting() throws Exception {
        UUID document=document(), workspace=UUID.randomUUID(), meeting=UUID.randomUUID();
        assertThatThrownBy(() -> origins.recordVerifiedSource(document,context(workspace),meeting,
                ArchiveDocumentKind.SIGNED_COPY,null,1,"d".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> origins.recordVerifiedSource(document,context(workspace),meeting,
                ArchiveDocumentKind.MEETING_ATTACHMENT,null,null,"not-a-checksum")).isInstanceOf(IllegalArgumentException.class);
        assertThat(origins.inWorkspace(workspace).collectList().block()).isEmpty();
    }
}
