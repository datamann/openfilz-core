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
        return new ArchivePolicyClient(WebClient.builder(),server.url("/token").uri(),server.url("/policy").uri(),"policy","server-secret");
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
}
