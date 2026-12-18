package org.openfilz.dms.archive;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.service.IndexNameProvider;
import org.openfilz.dms.security.OidcActor;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.opensearch.core.*;
import org.opensearch.client.opensearch.core.search.TotalHitsRelation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArchiveSearchControllerTest {
    ArchiveDocumentAccess access=mock(ArchiveDocumentAccess.class);
    ArchiveDocumentOrigins origins=mock(ArchiveDocumentOrigins.class);
    OpenSearchAsyncClient client=mock(OpenSearchAsyncClient.class);
    IndexNameProvider index=mock(IndexNameProvider.class);
    ObjectProvider<OpenSearchAsyncClient> clients=mock(ObjectProvider.class);
    ObjectProvider<IndexNameProvider> indexes=mock(ObjectProvider.class);
    ArchiveSearchController search=new ArchiveSearchController(access,origins,clients,indexes,mock(ArchiveAccessAudit.class));
    UUID workspace=UUID.randomUUID(),meeting=UUID.randomUUID(),visible=UUID.randomUUID(),privateId=UUID.randomUUID();
    ArchiveAccessContext context=new ArchiveAccessContext(new OidcActor("https://issuer",UUID.randomUUID().toString()),workspace,UUID.randomUUID(),Set.of("READER"));
    ArchiveDocumentOrigin origin(UUID id,ArchiveDocumentKind kind,UUID tenant) {
        return new ArchiveDocumentOrigin(id,tenant,meeting,kind,UUID.randomUUID(),1,"a".repeat(64),"issuer","actor",null);
    }
    void authorizedScope() {
        when(access.scope(context)).thenReturn(Mono.just(new ArchivePolicyClient.Snapshot(workspace,context.contextId(),UUID.fromString(context.actor().subject()),
                "Party","Reader",false,false,List.of(meeting),List.of())));
        when(origins.inWorkspace(workspace)).thenReturn(Flux.just(origin(visible,ArchiveDocumentKind.APPROVED_PROTOCOL,workspace),
                origin(privateId,ArchiveDocumentKind.MEETING_ATTACHMENT,workspace),origin(UUID.randomUUID(),ArchiveDocumentKind.APPROVED_PROTOCOL,UUID.randomUUID())));
        when(clients.getIfAvailable()).thenReturn(client);when(indexes.getIfAvailable()).thenReturn(index);
        when(index.getDocumentsIndexName()).thenReturn("archive-documents");
    }
    @Test void queryFiltersAuthorizedIdsBeforeSearchCountsAndSnippets() throws Exception {
        authorizedScope();
        var response=new SearchResponse.Builder<ArchiveSearchController.IndexedFile>()
                .took(1).timedOut(false).shards(shards->shards.total(1).successful(1).failed(0))
                .hits(hits->hits.total(total->total.value(1).relation(TotalHitsRelation.Eq)).hits(hit->hit.index("archive-documents").id(visible.toString())
                        .source(new ArchiveSearchController.IndexedFile("Annual.pdf")).highlight(Map.of("content",List.of("Authorized excerpt"))))).build();
        when(client.search(any(SearchRequest.class),eq(ArchiveSearchController.IndexedFile.class))).thenReturn(CompletableFuture.completedFuture(response));
        var results=search.find(context,"budget",0,20).block();
        assertThat(results.total()).isEqualTo(1);assertThat(results.documents()).hasSize(1);
        assertThat(results.documents().getFirst().excerpt()).isEqualTo("Authorized excerpt");
        var request=org.mockito.ArgumentCaptor.forClass(SearchRequest.class);
        verify(client).search(request.capture(),eq(ArchiveSearchController.IndexedFile.class));
        assertThat(request.getValue().query().bool().filter().getFirst().ids().values()).containsExactly(visible.toString());
        assertThat(request.getValue().query().bool().filter().get(1).term().field()).isEqualTo("active");
        assertThat(request.getValue().trackTotalHits().enabled()).isTrue();
    }
    @Test void emptyOrRevokedScopeDoesNotCallSearch() {
        authorizedScope();when(origins.inWorkspace(workspace)).thenReturn(Flux.empty());
        assertThat(search.find(context,"budget",0,20).block().total()).isZero();verifyNoInteractions(client);
        when(access.scope(context)).thenReturn(Mono.error(new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED)));
        assertThatThrownBy(()->search.find(context,"budget",0,20).block()).isInstanceOf(ResponseStatusException.class);verifyNoInteractions(client);
    }
    @Test void selectedMeetingFilterRunsBeforeSearchAndCannotWidenPermissionScope() {
        authorizedScope();
        assertThat(search.find(context,"budget",0,20,UUID.randomUUID()).block().total()).isZero();
        verifyNoInteractions(client);
    }
    @Test void disabledSearchAndOversizedQueriesNeverFallBackToGlobalSearch() {
        authorizedScope();when(clients.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(()->search.find(context,"budget",0,20).block()).isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(503));
        assertThatThrownBy(()->search.find(context,"x".repeat(501),0,20).block()).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->search.find(context,"budget",Integer.MAX_VALUE,100).block()).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(client);
    }
}
