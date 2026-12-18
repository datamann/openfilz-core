package org.openfilz.dms.archive;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/archive/documents")
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveUploadController {
    private final ArchiveUploadService uploads;
    public ArchiveUploadController(ArchiveUploadService uploads){this.uploads=uploads;}
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<ArchiveReadController.FileInfo>> upload(@AuthenticationPrincipal Jwt jwt,
            @RequestParam UUID meetingId,@RequestPart("file") FilePart file) {
        return uploads.upload(ArchiveReadController.identity(jwt),meetingId,file)
                .map(info->ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(info));
    }
}
