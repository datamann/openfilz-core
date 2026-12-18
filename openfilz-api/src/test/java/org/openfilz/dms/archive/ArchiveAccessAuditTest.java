package org.openfilz.dms.archive;

import java.util.Set;
import java.util.UUID;
import java.sql.DriverManager;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.security.OidcActor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.r2dbc.core.DatabaseClient;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class ArchiveAccessAuditTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:18.6-trixie");
    @Test void actorWorkspaceAndContextArePreservedAndTheAuditCannotBeRewritten() throws Exception {
        try(var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var statement=connection.createStatement();
            var input=new ClassPathResource("db/migration/V1_202612181000__archive_access_audit.sql").getInputStream()) {
            statement.execute(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
        var factory=ConnectionFactories.get(ConnectionFactoryOptions.builder().option(DRIVER,"postgresql").option(HOST,postgres.getHost())
                .option(PORT,postgres.getFirstMappedPort()).option(USER,postgres.getUsername()).option(PASSWORD,postgres.getPassword()).option(DATABASE,postgres.getDatabaseName()).build());
        var database=DatabaseClient.create(factory);
        var context=new ArchiveAccessContext(new OidcActor("https://issuer.example.test",UUID.randomUUID().toString()),UUID.randomUUID(),UUID.randomUUID(),Set.of("READER"));
        UUID document=UUID.randomUUID();
        new ArchiveAccessAudit(database).record(context,ArchiveAccessAudit.Action.DOWNLOAD_AUTHORIZED,document).block();
        var row=database.sql("SELECT * FROM archive_access_audit").fetch().one().block();
        assertThat(row).containsEntry("workspace_id",context.workspaceId()).containsEntry("access_context_id",context.contextId())
                .containsEntry("actor_issuer",context.actor().issuer()).containsEntry("actor_subject",context.actor().subject()).containsEntry("document_id",document);
        assertThatThrownBy(()->database.sql("UPDATE archive_access_audit SET actor_subject='different'").then().block()).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->database.sql("DELETE FROM archive_access_audit").then().block()).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
}
