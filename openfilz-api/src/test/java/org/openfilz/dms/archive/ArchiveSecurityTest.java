package org.openfilz.dms.archive;

import java.time.Instant;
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
                .subject("actor").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build()) : Mono.error(new BadJwtException("invalid")); }
        @Bean Probe probe() { return new Probe(); }
    }
    @RestController static class Probe {
        @GetMapping({"/api/v1/archive/context","/api/v1/documents","/actuator/health","/graphql","/mcp","/api/v1/signatures/public/example"})
        String probe() { return "ok"; }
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
    @Test void misconfiguredArchiveModeCannotStartWithoutAuthentication() {
        assertThatThrownBy(()->new ArchiveSecurity(true,false,"CLAIMS")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new ArchiveSecurity(false,true,"CLAIMS")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new ArchiveSecurity(false,false,"REALM_ACCESS")).isInstanceOf(IllegalStateException.class);
    }
}
