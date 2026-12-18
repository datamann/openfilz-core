package org.openfilz.dms.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.security.oauth2.jwt.Jwt;

/** A provider-qualified, stable actor identity; email is only a mutable display attribute. */
public record OidcActor(String issuer, String subject) {
    public OidcActor {
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()
                || issuer.indexOf('\0') >= 0 || subject.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("A verified issuer and subject are required");
        }
    }
    public static OidcActor fromVerifiedJwt(Jwt jwt) {
        return new OidcActor(jwt.getIssuer() == null ? null : jwt.getIssuer().toString(), jwt.getSubject());
    }
    /** Compact storage key; issuer and subject remain available separately for audit attribution. */
    public String storageKey() {
        try {
            return "oidc:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((issuer + "\0" + subject).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }
}
