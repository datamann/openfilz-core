package org.openfilz.dms.service.ai;

import java.net.URI;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Administrator-approved exact base URLs; users cannot choose the backend's network targets. */
@Component
public class SchemeOnlyAiBaseUrlPolicy implements AiBaseUrlPolicy {
    @Value("${openfilz.ai.allowed-base-urls:}")
    private String[] allowedBaseUrls = new String[0];

    @Override
    public String validate(String baseUrl) {
        String candidate = normalize(baseUrl);
        if (Arrays.stream(allowedBaseUrls).filter(s -> !s.isBlank())
                .map(SchemeOnlyAiBaseUrlPolicy::normalize).noneMatch(candidate::equals)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "This AI base URL is not approved by the server administrator");
        }
        return candidate;
    }

    private static String normalize(String value) {
        try {
            URI uri = URI.create(value == null ? "" : value.strip()).normalize();
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) throw new IllegalArgumentException();
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            return uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://"
                    + uri.getRawAuthority().toLowerCase(java.util.Locale.ROOT) + path;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid HTTP(S) AI base URL is required");
        }
    }
}
