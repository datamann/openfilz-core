package org.openfilz.dms.archive;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.openfilz.dms.service.StorageService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/archive")
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveReadController {
    public record FileInfo(UUID id,UUID meetingId,ArchiveDocumentKind kind,String name,Long size,OffsetDateTime createdAt) {
        static FileInfo of(ArchiveDocumentAccess.AuthorizedDocument value) {
            return new FileInfo(value.document().getId(),value.origin().meetingId(),value.origin().kind(),
                    value.document().getName(),value.document().getSize(),value.document().getCreatedAt());
        }
    }
    public record FilePage(java.util.List<FileInfo> documents,boolean hasMore,int page,int size) { }
    private final ArchiveDocumentAccess access;
    private final StorageService storage;
    private final ArchiveAccessAudit audit;
    public ArchiveReadController(ArchiveDocumentAccess access,StorageService storage,ArchiveAccessAudit audit) { this.access=access;this.storage=storage;this.audit=audit; }
    @GetMapping("/context")
    public Mono<ArchivePolicyClient.Snapshot> context(@AuthenticationPrincipal Jwt jwt) {return access.scope(identity(jwt));}
    @GetMapping("/documents")
    public Mono<ResponseEntity<FilePage>> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) UUID meetingId) {
        if(page<0 || size<1 || size>100 || (long)page*size+size>10000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var context=identity(jwt);
        return access.list(context).filter(value->meetingId==null || meetingId.equals(value.origin().meetingId())).skip((long)page*size).take(size+1L).map(FileInfo::of).collectList()
                .flatMap(files->audit.record(context,ArchiveAccessAudit.Action.LIST_AUTHORIZED,null).thenReturn(files))
                .map(files->ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new FilePage(java.util.List.copyOf(files.subList(0,Math.min(size,files.size()))),files.size()>size,page,size)));
    }
    @GetMapping("/documents/{id}")
    public Mono<FileInfo> info(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {var context=identity(jwt);return access.read(context,id).flatMap(value->audit.record(context,ArchiveAccessAudit.Action.READ_AUTHORIZED,id).thenReturn(FileInfo.of(value)));}
    @GetMapping("/documents/{id}/download")
    public Mono<ResponseEntity<Resource>> download(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        var context=identity(jwt);
        return access.read(context,id).flatMap(value->audit.record(context,ArchiveAccessAudit.Action.DOWNLOAD_AUTHORIZED,id)
                .then(storage.loadFile(value.document().getStoragePath()))
                .map(resource->ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-Content-Type-Options","nosniff")
                        .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
                                .filename(value.document().getName(),java.nio.charset.StandardCharsets.UTF_8).build().toString())
                        .body((Resource)resource)));
    }
    static ArchiveAccessContext identity(Jwt jwt) {
        try { return ArchiveAccessContext.fromVerifiedJwt(jwt); }
        catch(BadJwtException invalid) { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid archive context"); }
    }
}
