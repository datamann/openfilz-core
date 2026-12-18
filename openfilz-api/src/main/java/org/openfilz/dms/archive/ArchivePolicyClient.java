package org.openfilz.dms.archive;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/** Machine-authenticated, fresh decisions. Only the machine credential is cached, never user permissions. */
@Service
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchivePolicyClient {
    public record MeetingChoice(UUID id,String title,LocalDate date) { }
    public record Snapshot(UUID workspaceId,UUID accessContextId,UUID subject,String workspaceName,String displayName,
            boolean boardReader,boolean uploader,List<UUID> approvedAnnualMeetings,List<MeetingChoice> uploadMeetings) {
        public Snapshot {
            java.util.Objects.requireNonNull(workspaceId); java.util.Objects.requireNonNull(accessContextId);
            java.util.Objects.requireNonNull(subject);
            approvedAnnualMeetings=List.copyOf(approvedAnnualMeetings); uploadMeetings=List.copyOf(uploadMeetings);
        }
        public boolean allows(ArchiveDocumentOrigin origin) {
            return workspaceId.equals(origin.workspaceId()) && (boardReader ||
                    origin.kind().immutableArtifact() && approvedAnnualMeetings.contains(origin.meetingId()));
        }
    }
    record Request(UUID workspaceId,UUID accessContextId,UUID subject) { }
    record Credential(String access_token,Long expires_in) { }
    public record Ingestion(UUID jobId,UUID leaseId,UUID workspaceId,UUID meetingId,String kind,UUID sourceId,int sourceVersion,
            String filename,String checksum,String initiatorIssuer,UUID initiatorId) { }
    @Value("${openfilz.archive.policy.ingestion-uri:}")
    private String ingestionUri;
    private final boolean internalHttp;
    private final WebClient client;
    private final URI policyUri;
    private final Mono<Credential> credential;
    public ArchivePolicyClient(WebClient.Builder builder,
            @Value("${openfilz.archive.policy.token-uri}") URI tokenUri,
            @Value("${openfilz.archive.policy.authorization-uri}") URI policyUri,
            @Value("${openfilz.archive.policy.client-id:openfilz-policy}") String clientId,
            @Value("${openfilz.archive.policy.client-secret}") String secret,
            @Value("${openfilz.archive.policy.allow-internal-http:false}") boolean internalHttp) {
        requireSecureEndpoint(tokenUri,internalHttp); requireSecureEndpoint(policyUri,internalHttp);
        this.internalHttp=internalHttp;
        this.client=builder.clone().codecs(codecs->codecs.defaultCodecs().maxInMemorySize(2*1024*1024)).build();
        this.policyUri=policyUri;
        this.credential=Mono.defer(()->client.post().uri(tokenUri).headers(headers->headers.setBasicAuth(java.net.URLEncoder.encode(clientId,java.nio.charset.StandardCharsets.UTF_8),java.net.URLEncoder.encode(secret,java.nio.charset.StandardCharsets.UTF_8)))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type","client_credentials").with("scope","policy.evaluate"))
                .retrieve().bodyToMono(Credential.class).switchIfEmpty(Mono.error(new IllegalStateException("Missing machine token")))
                .timeout(Duration.ofSeconds(5)).map(token->{
                    if(token.access_token()==null || token.access_token().isBlank() || token.expires_in()==null || token.expires_in()<1)
                        throw new IllegalStateException("Invalid machine token response");
                    return token;
                })).cache(token->Duration.ofSeconds(Math.max(0,Math.min(token.expires_in(),300)-30)),
                        error->Duration.ZERO,()->Duration.ZERO);
    }
    public Mono<Snapshot> current(ArchiveAccessContext context) {
        return Mono.defer(()-> {
            UUID subject=UUID.fromString(context.actor().subject());
            return credential.flatMap(token->client.post().uri(policyUri)
                    .headers(headers->headers.setBearerAuth(token.access_token()))
                    .bodyValue(new Request(context.workspaceId(),context.contextId(),subject))
                    .retrieve().onStatus(status->status.value()==403,response->response.releaseBody()
                            .then(Mono.just(new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Archive context inactive"))))
                    .bodyToMono(Snapshot.class).timeout(Duration.ofSeconds(5))
                    .switchIfEmpty(Mono.error(new IllegalStateException("Missing policy decision")))
                    .map(snapshot->{
                        if(!context.workspaceId().equals(snapshot.workspaceId()) || !context.contextId().equals(snapshot.accessContextId())
                                || !subject.equals(snapshot.subject())) throw new IllegalStateException("Policy context mismatch");
                        return snapshot;
                    }));
        }).onErrorMap(error-> !(error instanceof ResponseStatusException status && status.getStatusCode().value()==401),
                error->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Archive authorization unavailable",error));
    }
    public Mono<Ingestion> ingestion(UUID job,UUID lease) {
        return Mono.defer(()-> {
            if(ingestionUri==null || ingestionUri.isBlank())return Mono.error(new IllegalStateException("Ingestion policy endpoint missing"));
            URI endpoint=URI.create(ingestionUri);requireSecureEndpoint(endpoint,internalHttp);
            return credential.flatMap(token->client.post().uri(endpoint).headers(headers->headers.setBearerAuth(token.access_token()))
                    .bodyValue(java.util.Map.of("jobId",job,"leaseId",lease)).retrieve()
                    .onStatus(status->status.value()==403,response->response.releaseBody().then(Mono.just(new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Archive job lease inactive"))))
                    .bodyToMono(Ingestion.class).timeout(Duration.ofSeconds(5)))
                    .switchIfEmpty(Mono.error(new IllegalStateException("Missing ingestion decision")))
                    .map(decision->{if(!job.equals(decision.jobId()) || !lease.equals(decision.leaseId()))throw new IllegalStateException("Ingestion lease mismatch");return decision;});
        }).onErrorMap(error->!(error instanceof ResponseStatusException status && status.getStatusCode().value()==401),
                error->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Ingestion authorization unavailable",error));
    }
    static void requireSecureEndpoint(URI uri) {requireSecureEndpoint(uri,false);}
    static void requireSecureEndpoint(URI uri,boolean internalHttp) {
        String host=uri.getHost();
        boolean local=host!=null && List.of("localhost","127.0.0.1","[::1]").contains(host);
        boolean internal=internalHttp && host!=null && host.matches("[a-zA-Z][a-zA-Z0-9-]*");
        if(host==null || uri.getUserInfo()!=null || uri.getFragment()!=null || uri.getQuery()!=null ||
                !("https".equals(uri.getScheme()) || (local || internal) && "http".equals(uri.getScheme())))
            throw new IllegalArgumentException("Policy endpoints require HTTPS, loopback, or explicit isolated service-name HTTP");
    }
}
