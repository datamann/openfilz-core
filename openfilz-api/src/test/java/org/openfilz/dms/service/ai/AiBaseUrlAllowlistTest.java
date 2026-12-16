package org.openfilz.dms.service.ai;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
class AiBaseUrlAllowlistTest {
    @Test void defaultsRejectInternalAndPublicUserTargets() {
        var policy = new SchemeOnlyAiBaseUrlPolicy();
        for (String url : new String[]{"http://127.0.0.1:8080", "http://169.254.169.254", "https://example.com/v1"})
            assertThrows(ResponseStatusException.class, () -> policy.validate(url));
    }
    @Test void onlyAdministratorApprovedExactBasesAreAccepted() {
        var policy = new SchemeOnlyAiBaseUrlPolicy();
        ReflectionTestUtils.setField(policy, "allowedBaseUrls", new String[]{"http://ollama:11434/v1"});
        assertEquals("http://ollama:11434/v1", policy.validate("http://ollama:11434/v1/"));
        for (String url : new String[]{"http://ollama:8080/v1", "http://ollama:11434/redirect", "http://ollama:11434/v1?url=x", "http://user@ollama:11434/v1"})
            assertThrows(ResponseStatusException.class, () -> policy.validate(url));
    }
}
