package org.openfilz.dms.archive;

import java.net.URI;
import java.util.Set;
import java.util.UUID;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.security.OidcActor;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class ArchivePolicyClientTest {
    ArchiveAccessContext context=new ArchiveAccessContext(new OidcActor("https://issuer.example.test",UUID.randomUUID().toString()),
            UUID.randomUUID(),UUID.randomUUID(),Set.of("READER"));
    MockResponse json(String body) {return new MockResponse().setHeader("Content-Type","application/json").setBody(body);}
    ArchivePolicyClient client(MockWebServer server) {
        return new ArchivePolicyClient(WebClient.builder(),server.url("/token").uri(),server.url("/policy").uri(),"policy","server-secret",false);
    }
    String decision(UUID workspace) {
        return "{\"workspaceId\":\""+workspace+"\",\"accessContextId\":\""+context.contextId()+"\",\"subject\":\""+context.actor().subject()+
                "\",\"boardReader\":false,\"uploader\":false,\"approvedAnnualMeetings\":[],\"uploadMeetings\":[]}";
    }
    @Test void decisionsAreFreshEvenWhileTheMachineTokenIsCached() throws Exception {
        try(var server=new MockWebServer()) {
            server.start();server.enqueue(json("{\"access_token\":\"machine-token\",\"expires_in\":300}"));
            server.enqueue(json(decision(context.workspaceId()))); server.enqueue(new MockResponse().setResponseCode(403));
            var client=client(server);
            assertThat(client.current(context).block().workspaceId()).isEqualTo(context.workspaceId());
            assertThatThrownBy(()->client.current(context).block()).isInstanceOfSatisfying(ResponseStatusException.class,
                    error->assertThat(error.getStatusCode().value()).isEqualTo(401));
            assertThat(server.getRequestCount()).isEqualTo(3);
            assertThat(server.takeRequest().getHeader("Authorization")).startsWith("Basic ");
            assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer machine-token");
            assertThat(server.takeRequest().getBody().readUtf8()).contains(context.contextId().toString(),context.actor().subject());
        }
    }
    @Test void policyOutageAndMismatchedWorkspaceFailClosed() throws Exception {
        try(var server=new MockWebServer()) {
            server.start();server.enqueue(json("{\"access_token\":\"machine-token\",\"expires_in\":300}"));
            server.enqueue(json(decision(UUID.randomUUID())));server.enqueue(new MockResponse().setResponseCode(500));
            var client=client(server);
            for(int i=0;i<2;i++) assertThatThrownBy(()->client.current(context).block()).isInstanceOfSatisfying(ResponseStatusException.class,
                    error->assertThat(error.getStatusCode().value()).isEqualTo(503));
        }
    }
    @Test void untrustedTransportConfigurationIsRejected() {
        for(String endpoint:Set.of("http://policy.example.test/auth","https://user:secret@policy.example.test/auth","https://policy.example.test/auth?target=other"))
            assertThatThrownBy(()->ArchivePolicyClient.requireSecureEndpoint(URI.create(endpoint))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void oauthBasicCredentialsAreFormEncodedBeforeBase64() throws Exception {
        try(var server=new MockWebServer()) {
            server.start();server.enqueue(json("{\"access_token\":\"machine-token\",\"expires_in\":300}"));
            server.enqueue(json(decision(context.workspaceId())));
            var client=new ArchivePolicyClient(WebClient.builder(),server.url("/token").uri(),server.url("/policy").uri(),"policy+client","secret+with%chars",false);
            client.current(context).block();
            String basic=server.takeRequest().getHeader("Authorization").substring("Basic ".length());
            assertThat(new String(java.util.Base64.getDecoder().decode(basic),java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("policy%2Bclient:secret%2Bwith%25chars");
        }
    }
    @Test void ingestionMetadataCannotSubstituteAnotherLease() throws Exception {
        try(var server=new MockWebServer()) {
            server.start();server.enqueue(json("{\"access_token\":\"machine-token\",\"expires_in\":300}"));
            UUID job=UUID.randomUUID(),lease=UUID.randomUUID();
            server.enqueue(json("{\"jobId\":\""+job+"\",\"leaseId\":\""+UUID.randomUUID()+"\"}"));
            var client=client(server);
            org.springframework.test.util.ReflectionTestUtils.setField(client,"ingestionUri",server.url("/ingest-policy").toString());
            assertThatThrownBy(()->client.ingestion(job,lease).block()).isInstanceOfSatisfying(ResponseStatusException.class,
                    error->assertThat(error.getStatusCode().value()).isEqualTo(503));
        }
    }

    @Test void privateDockerServiceHttpNeedsExplicitConfiguration() {
        var uri=URI.create("http://pf-api:8080/api/internal/openfile/authorization");
        assertThatThrownBy(()->ArchivePolicyClient.requireSecureEndpoint(uri)).isInstanceOf(IllegalArgumentException.class);
        ArchivePolicyClient.requireSecureEndpoint(uri,true);
        assertThatThrownBy(()->ArchivePolicyClient.requireSecureEndpoint(URI.create("http://remote.example/authorization"),true)).isInstanceOf(IllegalArgumentException.class);
    }

}
