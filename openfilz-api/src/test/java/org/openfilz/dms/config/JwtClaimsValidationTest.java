package org.openfilz.dms.config;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.security.SecurityService;
import org.springframework.security.oauth2.jwt.Jwt;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
class JwtClaimsValidationTest {
    @Test void validatesIssuerAndResourceAudienceIndependently() {
        var config = new DefaultAuthSecurityConfig(mock(SecurityService.class), new CommonProperties());
        config.issuerUri = "https://auth.example/realms/openfilz";
        config.audiences = new String[]{"openfilz-api"};
        var validator = config.tokenValidator();
        assertFalse(validator.validate(token(config.issuerUri, "openfilz-api")).hasErrors());
        assertTrue(validator.validate(token("https://other.example", "openfilz-api")).hasErrors());
        assertTrue(validator.validate(token(config.issuerUri, "unrelated-api")).hasErrors());
    }
    private static Jwt token(String issuer, String audience) {
        return Jwt.withTokenValue("signed-elsewhere").header("alg", "RS256").issuer(issuer)
                .audience(List.of(audience)).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }
}
