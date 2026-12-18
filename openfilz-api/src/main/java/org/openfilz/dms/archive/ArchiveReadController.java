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
    private final ArchiveDocumentAccess access;
    private final StorageService storage;
    public ArchiveReadController(ArchiveDocumentAccess access,StorageService storage) { this.access=access;this.storage=storage; }
    @GetMapping("/context")
    public Mono<ArchivePolicyClient.Snapshot> context(@AuthenticationPrincipal Jwt jwt) {return access.scope(identity(jwt));}
    @GetMapping("/documents")
    public Flux<FileInfo> list(@AuthenticationPrincipal Jwt jwt) {return access.list(identity(jwt)).map(FileInfo::of);}
    @GetMapping("/documents/{id}")
    public Mono<FileInfo> info(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {return access.read(identity(jwt),id).map(FileInfo::of);}
    @GetMapping("/documents/{id}/download")
    public Mono<ResponseEntity<Resource>> download(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        return access.read(identity(jwt),id).flatMap(value->storage.loadFile(value.document().getStoragePath())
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
