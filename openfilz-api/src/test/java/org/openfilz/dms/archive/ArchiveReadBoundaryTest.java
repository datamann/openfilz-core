package org.openfilz.dms.archive;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.service.StorageService;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArchiveReadBoundaryTest {
    static final UUID WORKSPACE=UUID.randomUUID(),OTHER=UUID.randomUUID(),SUBJECT=UUID.randomUUID(),CONTEXT=UUID.randomUUID(),MEETING=UUID.randomUUID(),DOCUMENT=UUID.randomUUID();
    @Configuration(proxyBeanMethods=false) @EnableWebFlux @EnableWebFluxSecurity
    @Import({ArchiveSecurity.class,ArchiveReadController.class,ArchiveDocumentAccess.class})
    static class Config { }
    Jwt token(String value) {
        return Jwt.withTokenValue(value).header("alg","RS256").issuer("https://issuer.example.test").subject(SUBJECT.toString())
                .claim("roles",List.of("READER")).claim("workspace_id",(value.equals("foreign")?OTHER:WORKSPACE).toString()).claim("access_context_id",CONTEXT.toString()).build();
    }
    @Test void authenticatedDownloadStillRequiresMatchingWorkspaceProvenanceAndWritesStableAudit() {
        var policy=mock(ArchivePolicyClient.class);var origins=mock(ArchiveDocumentOrigins.class);var repository=mock(DocumentRepository.class);
        var storage=mock(StorageService.class);var audit=mock(ArchiveAccessAudit.class);
        when(policy.current(any())).thenAnswer(invocation->{ArchiveAccessContext context=invocation.getArgument(0);
            return Mono.just(new ArchivePolicyClient.Snapshot(context.workspaceId(),CONTEXT,SUBJECT,"Party","Reader",false,false,List.of(MEETING),List.of()));});
        var origin=new ArchiveDocumentOrigin(DOCUMENT,WORKSPACE,MEETING,ArchiveDocumentKind.APPROVED_PROTOCOL,UUID.randomUUID(),1,"a".repeat(64),"issuer","actor",null);
        when(origins.find(WORKSPACE,DOCUMENT)).thenReturn(Mono.just(origin));when(origins.find(OTHER,DOCUMENT)).thenReturn(Mono.empty());
        when(repository.findByIdAndActive(DOCUMENT,true)).thenReturn(Mono.just(Document.builder().id(DOCUMENT).name("annual.pdf").storagePath("private-key").build()));
        doReturn(Mono.just(new ByteArrayResource("%PDF-authorized".getBytes()))).when(storage).loadFile("private-key");
        when(audit.record(any(),any(),any())).thenReturn(Mono.empty());
        try(var context=new AnnotationConfigApplicationContext()) {
            context.setEnvironment(new MockEnvironment().withProperty("openfilz.archive.enabled","true").withProperty("openfilz.security.no-auth","false").withProperty("openfilz.security.role-token-lookup","CLAIMS"));
            context.registerBean(ArchivePolicyClient.class,()->policy);context.registerBean(ArchiveDocumentOrigins.class,()->origins);
            context.registerBean(DocumentRepository.class,()->repository);context.registerBean(StorageService.class,()->storage);context.registerBean(ArchiveAccessAudit.class,()->audit);
            context.registerBean(ReactiveJwtDecoder.class,()->value->Mono.just(token(value)));context.register(Config.class);context.refresh();
            var client=WebTestClient.bindToApplicationContext(context).build();
            client.get().uri("/api/v1/archive/documents/"+DOCUMENT+"/download").header("Authorization","Bearer valid").exchange()
                    .expectStatus().isOk().expectHeader().valueEquals("Cache-Control","no-store").expectBody(String.class).isEqualTo("%PDF-authorized");
            verify(audit).record(argThat(actor->actor.workspaceId().equals(WORKSPACE) && actor.actor().issuer().equals("https://issuer.example.test") && actor.actor().subject().equals(SUBJECT.toString())),
                    eq(ArchiveAccessAudit.Action.DOWNLOAD_AUTHORIZED),eq(DOCUMENT));
            clearInvocations(storage,repository,audit);
            client.get().uri("/api/v1/archive/documents/"+DOCUMENT+"/download").header("Authorization","Bearer foreign").exchange().expectStatus().isNotFound();
            verifyNoInteractions(storage,repository,audit);
            for(String path:List.of("/graphql","/api/v1/documents/"+DOCUMENT+"/download","/api/v1/thumbnails/img/"+DOCUMENT,"/mcp"))
                client.get().uri(path).header("Authorization","Bearer valid").exchange().expectStatus().isForbidden();
            verifyNoInteractions(storage,repository,audit);
            when(origins.inWorkspace(WORKSPACE)).thenReturn(Flux.range(0,25).map(number->new ArchiveDocumentOrigin(UUID.randomUUID(),WORKSPACE,MEETING,
                    ArchiveDocumentKind.APPROVED_PROTOCOL,UUID.randomUUID(),1,"a".repeat(64),"issuer","actor",null)));
            when(repository.findByIdAndActive(any(),eq(true))).thenAnswer(invocation->Mono.just(Document.builder().id(invocation.getArgument(0)).name("Allowed.pdf").build()));
            client.get().uri("/api/v1/archive/documents?page=0&size=20").header("Authorization","Bearer valid").exchange().expectStatus().isOk()
                    .expectHeader().valueEquals("Cache-Control","no-store").expectBody().jsonPath("$.documents.length()").isEqualTo(20)
                    .jsonPath("$.hasMore").isEqualTo(true).jsonPath("$.total").doesNotExist();
            verify(repository,times(21)).findByIdAndActive(any(),eq(true));
            client.get().uri("/api/v1/archive/documents?size=101").header("Authorization","Bearer valid").exchange().expectStatus().isBadRequest();
        }
    }
}
