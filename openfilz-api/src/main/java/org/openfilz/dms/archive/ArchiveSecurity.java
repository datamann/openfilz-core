package org.openfilz.dms.archive;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.web.server.BearerTokenServerAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.server.BearerTokenServerAccessDeniedHandler;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;

/** Dedicated integration deployment: no legacy route may bypass the archive policy boundary. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveSecurity {
    public ArchiveSecurity(@Value("${openfilz.security.no-auth:true}") boolean noAuth,
            @Value("${openfilz.security.custom-roles:false}") boolean custom,
            @Value("${openfilz.security.role-token-lookup:REALM_ACCESS}") String lookup) {
        if(noAuth || custom || !"CLAIMS".equals(lookup))
            throw new IllegalStateException("Archive mode requires authenticated, standard CLAIMS roles");
    }
    @Bean
    @Order(-100)
    SecurityWebFilterChain archivePerimeter(ServerHttpSecurity http,ReactiveJwtDecoder decoder) {
        ServerAuthenticationEntryPoint unauthorized = (exchange, error) -> {
            ArchiveDeniedEvents.record(exchange, 401, null);
            return new BearerTokenServerAuthenticationEntryPoint().commence(exchange, error);
        };
        ServerAccessDeniedHandler forbidden = (exchange, error) -> exchange.getPrincipal()
                .ofType(Authentication.class).map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty())
                .flatMap(principal -> {
                    ArchiveDeniedEvents.record(exchange, 403, principal.orElse(null));
                    return new BearerTokenServerAccessDeniedHandler().handle(exchange, error);
                });
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache->cache.requestCache(NoOpServerRequestCache.getInstance()))
                .authorizeExchange(routes->routes
                        .pathMatchers(HttpMethod.GET,"/actuator/health","/actuator/health/liveness","/actuator/health/readiness").permitAll()
                        .pathMatchers("/api/v1/archive/**").authenticated().anyExchange().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .addFilterAfter((exchange, chain) -> exchange.getPrincipal()
                        .ofType(Authentication.class).map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty())
                        .flatMap(principal -> {
                            exchange.getResponse().beforeCommit(() -> {
                                var status = exchange.getResponse().getStatusCode();
                                if (status != null && status.isError())
                                    ArchiveDeniedEvents.record(exchange, status.value(), principal.orElse(null));
                                return reactor.core.publisher.Mono.empty();
                            });
                            return chain.filter(exchange);
                        }), SecurityWebFiltersOrder.AUTHORIZATION)
                .oauth2ResourceServer(resource->resource.authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden).jwt(jwt->jwt.jwtDecoder(decoder))).build();
    }
}
