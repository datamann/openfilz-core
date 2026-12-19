package org.openfilz.dms.archive;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;

/** Operational denial events; never include URL parameters, headers or document data. */
final class ArchiveDeniedEvents {
    private static final Logger LOG = LoggerFactory.getLogger(ArchiveDeniedEvents.class);

    private ArchiveDeniedEvents() {}

    static void record(ServerWebExchange exchange, int status, Authentication authentication) {
        String actor = "anonymous";
        String workspace = "none";
        if (authentication instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            actor = uuid(jwt.getToken().getSubject());
            workspace = uuid(jwt.getToken().getClaims().get("workspace_id"));
        }
        String path = exchange.getRequest().getPath().value();
        String route = path.startsWith("/api/v1/archive/") ? "archive" : "perimeter";
        LOG.warn("archive_denied status={} route={} actor={} workspace={}", status, route, actor, workspace);
    }

    private static String uuid(Object value) {
        if (!(value instanceof String text) || text.length() != 36) return "unavailable";
        try { return UUID.fromString(text).toString(); }
        catch (IllegalArgumentException invalid) { return "unavailable"; }
    }
}
