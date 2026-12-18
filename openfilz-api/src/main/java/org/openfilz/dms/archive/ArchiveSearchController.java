package org.openfilz.dms.archive;

import java.util.*;
import org.openfilz.dms.service.IndexNameProvider;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/archive/search")
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveSearchController {
    public record IndexedFile(String name) { }
    public record Hit(UUID id,UUID meetingId,ArchiveDocumentKind kind,String name,String excerpt) { }
    public record Results(long total,List<Hit> documents,int page,int size) { }
    private final ArchiveDocumentAccess access;
    private final ArchiveDocumentOrigins origins;
    private final ArchiveAccessAudit audit;
    private final ObjectProvider<OpenSearchAsyncClient> clients;
    private final ObjectProvider<IndexNameProvider> indexes;
    public ArchiveSearchController(ArchiveDocumentAccess access,ArchiveDocumentOrigins origins,
            ObjectProvider<OpenSearchAsyncClient> clients,ObjectProvider<IndexNameProvider> indexes,ArchiveAccessAudit audit) {
        this.access=access;this.origins=origins;this.clients=clients;this.indexes=indexes;this.audit=audit;
    }
    @GetMapping
    public Mono<ResponseEntity<Results>> search(@AuthenticationPrincipal Jwt jwt,@RequestParam String q,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) UUID meetingId) {
        var context=ArchiveReadController.identity(jwt);
        return find(context,q,page,size,meetingId).flatMap(result->audit.record(context,ArchiveAccessAudit.Action.SEARCH_AUTHORIZED,null).thenReturn(result))
                .map(result->ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result));
    }
    Mono<Results> find(ArchiveAccessContext context,String query,int page,int size) { return find(context,query,page,size,null); }
    Mono<Results> find(ArchiveAccessContext context,String query,int page,int size,UUID meetingId) {
        if(query==null || query.isBlank() || query.length()>500 || page<0 || size<1 || size>100 || (long)page*size+size>10000)
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid search query or pagination"));
        return access.scope(context).flatMapMany(scope->origins.inWorkspace(context.workspaceId()).filter(scope::allows).filter(origin->meetingId==null || meetingId.equals(origin.meetingId())))
                // Terms filters have a finite index limit. Never drop the authorization
                // filter when a workspace exceeds capacity; refuse safely instead.
                .take(20001).collectList().flatMap(allowed->{
                    if(allowed.size()>20000)return Mono.error(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Archive search scope exceeds supported capacity"));
                    if(allowed.isEmpty())return Mono.just(new Results(0,List.of(),page,size));
                    return execute(allowed,query.strip(),page,size);
                });
    }
    private Mono<Results> execute(List<ArchiveDocumentOrigin> allowed,String query,int page,int size) {
        return Mono.defer(()-> {
            var client=clients.getIfAvailable();var index=indexes.getIfAvailable();
            if(client==null || index==null)return Mono.error(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Archive content search is disabled"));
            var catalog=new HashMap<String,ArchiveDocumentOrigin>();
            allowed.forEach(origin->catalog.put(origin.documentId().toString(),origin));
            var request=new SearchRequest.Builder().index(index.getDocumentsIndexName())
                    .from(page*size).size(size).trackTotalHits(total->total.enabled(true))
                    .query(root->root.bool(bool->bool
                            .filter(filter->filter.ids(ids->ids.values(new ArrayList<>(catalog.keySet()))))
                            .filter(filter->filter.term(term->term.field("active").value(FieldValue.of(true))))
                            .must(match->match.multiMatch(text->text.query(query).fields("content","name")))))
                    .source(source->source.filter(filter->filter.includes("name")))
                    .highlight(highlight->highlight.fields("content",field->field.preTags("").postTags("").fragmentSize(180).numberOfFragments(1)))
                    .build();
            try {
                return Mono.fromFuture(client.search(request,IndexedFile.class)).map(response->{
                    List<Hit> hits=new ArrayList<>();
                    for(var hit:response.hits().hits()) {
                        var origin=catalog.get(hit.id());
                        if(origin==null || hit.source()==null)throw new IllegalStateException("Search returned an unauthorized document");
                        String excerpt=hit.highlight()==null?"":String.join(" … ",hit.highlight().getOrDefault("content",List.of()));
                        hits.add(new Hit(origin.documentId(),origin.meetingId(),origin.kind(),hit.source().name(),excerpt));
                    }
                    long total=response.hits().total()==null?hits.size():response.hits().total().value();
                    return new Results(total,List.copyOf(hits),page,size);
                });
            }catch(java.io.IOException error){return Mono.error(error);}
        }).onErrorMap(error->!(error instanceof ResponseStatusException),
                error->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Archive content search unavailable",error));
    }
}
