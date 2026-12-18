package org.openfilz.dms.archive;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.BadJwtException;
import static org.assertj.core.api.Assertions.*;

class ArchiveAccessContextTest {
    @Test void requiresServerBoundWorkspaceAndContextIndependentOfEmail() {
        UUID workspace=UUID.randomUUID(), context=UUID.randomUUID();
        var jwt = token(Map.of("workspace_id",workspace.toString(),"access_context_id",context.toString(),"roles",List.of("READER")));
        var parsed = ArchiveAccessContext.fromVerifiedJwt(jwt);
        assertThat(parsed.workspaceId()).isEqualTo(workspace);
        assertThat(parsed.contextId()).isEqualTo(context);
        assertThat(parsed.actor().subject()).isEqualTo("stable-account");
        assertThat(parsed.roles()).containsExactly("READER");
    }
    @Test void missingOrMalformedClaimsFailClosed() {
        for (Map<String,Object> claims : List.<Map<String,Object>>of(Map.of(),Map.of("workspace_id","0000"),
                Map.of("workspace_id",UUID.randomUUID().toString(),"access_context_id",UUID.randomUUID().toString(),"roles","ADMIN"),
                Map.of("workspace_id",UUID.randomUUID().toString(),"access_context_id",UUID.randomUUID().toString(),"roles",List.of("ADMIN",1)))) {
            assertThatThrownBy(() -> ArchiveAccessContext.fromVerifiedJwt(token(claims))).isInstanceOf(BadJwtException.class);
        }
    }
    private Jwt token(Map<String,Object> claims) {
        return Jwt.withTokenValue("verified").header("alg","RS256").issuer("https://protocolflow.example.test")
                .subject("stable-account").claims(values -> values.putAll(claims)).build();
    }
}
