package org.openfilz.dms.archive;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.openfilz.dms.security.OidcActor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.BadJwtException;

/** Parsed only after JWT signature, issuer, audience and timestamp validation. Not a permission decision. */
public record ArchiveAccessContext(OidcActor actor, UUID workspaceId, UUID contextId, Set<String> roles) {
    public ArchiveAccessContext {
        java.util.Objects.requireNonNull(actor);
        java.util.Objects.requireNonNull(workspaceId);
        java.util.Objects.requireNonNull(contextId);
        roles = Set.copyOf(roles);
    }
    public static ArchiveAccessContext fromVerifiedJwt(Jwt jwt) {
        try {
            Object roles = jwt.getClaims().get("roles");
            if (!(roles instanceof List<?> names) || names.isEmpty()
                    || names.stream().anyMatch(name -> !(name instanceof String value) || value.isBlank())) {
                throw new IllegalArgumentException("Expected non-empty role array");
            }
            return new ArchiveAccessContext(OidcActor.fromVerifiedJwt(jwt),
                    UUID.fromString(requiredString(jwt, "workspace_id")),
                    UUID.fromString(requiredString(jwt, "access_context_id")),
                    names.stream().map(String.class::cast).collect(java.util.stream.Collectors.toUnmodifiableSet()));
        } catch (IllegalArgumentException error) {
            throw new BadJwtException("Invalid archive identity or workspace context", error);
        }
    }
    private static String requiredString(Jwt jwt, String name) {
        Object value = jwt.getClaims().get(name);
        if (!(value instanceof String text) || text.isBlank()) throw new IllegalArgumentException("Missing archive context");
        UUID id = UUID.fromString(text);
        if (!id.toString().equalsIgnoreCase(text)) throw new IllegalArgumentException("Non-canonical UUID");
        return text;
    }
}
