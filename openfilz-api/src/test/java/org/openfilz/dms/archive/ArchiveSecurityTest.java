package org.openfilz.dms.archive;

import java.time.Instant;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.config.EnableWebFlux;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;

class ArchiveSecurityTest {
    @Configuration(proxyBeanMethods=false)
    @EnableWebFlux @EnableWebFluxSecurity
    @Import(ArchiveSecurity.class)
    static class Config {
        @Bean ReactiveJwtDecoder decoder() { return token-> token.equals("valid") ? Mono.just(Jwt.withTokenValue(token).header("alg","RS256")
                .subject("11111111-1111-4111-8111-111111111111").claim("workspace_id", "22222222-2222-4222-8222-222222222222").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build()) : Mono.error(new BadJwtException("invalid")); }
        @Bean Probe probe() { return new Probe(); }
    }
    @RestController static class Probe {
        @GetMapping({"/api/v1/archive/context","/api/v1/documents","/actuator/health","/graphql","/mcp","/api/v1/signatures/public/example"})
        String probe() { return "ok"; }
        @GetMapping("/api/v1/archive/unavailable")
        String unavailable() { throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE); }
    }
    @Test void archiveModeDeniesEveryLegacyRouteEvenForAuthenticatedCallers() {
        try(var context=new AnnotationConfigApplicationContext()) {
            context.setEnvironment(new MockEnvironment().withProperty("openfilz.archive.enabled","true")
                    .withProperty("openfilz.security.no-auth","false").withProperty("openfilz.security.role-token-lookup","CLAIMS"));
            context.register(Config.class);context.refresh();
            var client=WebTestClient.bindToApplicationContext(context).build();
            client.get().uri("/api/v1/archive/context").exchange().expectStatus().isUnauthorized();
            client.get().uri("/api/v1/archive/context").header("Authorization","Bearer valid").exchange().expectStatus().isOk();
            client.get().uri("/actuator/health").exchange().expectStatus().isOk();
            for(String path:new String[]{"/api/v1/documents","/graphql","/mcp","/api/v1/signatures/public/example","/api/v1/archive/../documents"})
                client.get().uri(path).header("Authorization","Bearer valid").exchange().expectStatus().is4xxClientError();
        }
    }
    @Test void deniedRequestsLogOnlyBoundedVerifiedIdentifiers() {
        Logger logger = (Logger) LoggerFactory.getLogger(ArchiveDeniedEvents.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start(); logger.addAppender(events);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(new MockEnvironment().withProperty("openfilz.archive.enabled","true")
                    .withProperty("openfilz.security.no-auth","false").withProperty("openfilz.security.role-token-lookup","CLAIMS"));
            context.register(Config.class); context.refresh();
            var client = WebTestClient.bindToApplicationContext(context).build();
            client.get().uri("/api/v1/archive/context?query=SECRET_QUERY").header("Authorization", "Bearer SECRET_TOKEN")
                    .exchange().expectStatus().isUnauthorized();
            client.get().uri("/api/v1/documents?name=SECRET_NAME").header("Authorization", "Bearer valid")
                    .exchange().expectStatus().isForbidden();
            client.get().uri("/api/v1/archive/missing?query=SECRET_QUERY").header("Authorization", "Bearer valid")
                    .exchange().expectStatus().isNotFound();
            client.get().uri("/api/v1/archive/context").header("Authorization", "Bearer valid")
                    .exchange().expectStatus().isOk();
            client.get().uri("/api/v1/archive/unavailable").header("Authorization", "Bearer valid")
                    .exchange().expectStatus().isEqualTo(503);
            assertThat(events.list).hasSize(4);
            assertThat(events.list.get(2).getFormattedMessage()).contains("status=404 route=archive actor=11111111-1111-4111-8111-111111111111");
            String messages = events.list.stream().map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));
            assertThat(messages).contains("status=401", "actor=anonymous", "status=403", "status=404",
                    "actor=11111111-1111-4111-8111-111111111111", "workspace=22222222-2222-4222-8222-222222222222")
                    .doesNotContain("SECRET", "Bearer", "query=", "/api/", "valid");
        } finally { logger.detachAppender(events); events.stop(); }
    }
    @Test void misconfiguredArchiveModeCannotStartWithoutAuthentication() {
        assertThatThrownBy(()->new ArchiveSecurity(true,false,"CLAIMS")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new ArchiveSecurity(false,true,"CLAIMS")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new ArchiveSecurity(false,false,"REALM_ACCESS")).isInstanceOf(IllegalStateException.class);
    }
}
