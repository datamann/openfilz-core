package org.openfilz.dms.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.assertj.core.api.Assertions.*;

class OidcActorTest {
    @Test void stableIdentityDoesNotDependOnEmailAndSeparatesIssuers() {
        var first = Jwt.withTokenValue("one").header("alg", "RS256").issuer("https://issuer-a.test")
                .subject("account-123").claim("email", "old@example.test").build();
        var renamed = Jwt.withTokenValue("two").header("alg", "RS256").issuer("https://issuer-a.test")
                .subject("account-123").claim("email", "new@example.test").build();
        var identity = OidcActor.fromVerifiedJwt(first);
        assertThat(identity).isEqualTo(OidcActor.fromVerifiedJwt(renamed));
        assertThat(identity.storageKey()).isEqualTo(OidcActor.fromVerifiedJwt(renamed).storageKey());
        assertThat(identity.storageKey()).isNotEqualTo(new OidcActor("https://issuer-b.test", "account-123").storageKey());
        assertThat(identity.storageKey()).doesNotContain("example.test");
    }
    @Test void missingIdentityIsNeverReplacedWithAnEmailOrAnonymousUser() {
        assertThatThrownBy(() -> new OidcActor("https://issuer.test", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OidcActor(null, "account")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OidcActor("https://issuer.test", "")).isInstanceOf(IllegalArgumentException.class);
    }
}
