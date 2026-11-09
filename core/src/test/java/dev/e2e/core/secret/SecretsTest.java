package dev.e2e.core.secret;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretsTest {

    @AfterEach
    void tearDown() {
        Secrets.clear();
    }

    @Test
    void masksRegisteredSecretOccurrences() {
        Secrets.register("Sup3rSecretValue!");
        String masked = Secrets.mask("login failed for user with pw=Sup3rSecretValue! retry");
        assertEquals("login failed for user with pw=*** retry", masked);
        assertFalse(masked.contains("Sup3rSecretValue!"));
    }

    @Test
    void maskLeavesTextWithoutSecretsUntouched() {
        Secrets.register("Sup3rSecretValue!");
        assertEquals("nothing to hide", Secrets.mask("nothing to hide"));
        assertEquals(null, Secrets.mask(null));
    }

    @Test
    void shortAndBlankSecretsAreIgnored() {
        Secrets.register("ab");
        Secrets.register("   ");
        Secrets.register(null);
        // Environment-derived secrets may legitimately be present on a dev
        // machine; only assert that nothing explicit was registered.
        assertEquals(environmentCount(), Secrets.knownCount());
        assertEquals("ab stays", Secrets.mask("ab stays"));
    }

    private static int environmentCount() {
        return Secrets.detectEnvSecrets(System.getenv()).size();
    }

    @Test
    void sensitiveNamesAreDetected() {
        assertTrue(Secrets.isSensitiveName("DB_PASSWORD"));
        assertTrue(Secrets.isSensitiveName("apiToken"));
        assertTrue(Secrets.isSensitiveName("client-secret"));
        assertTrue(Secrets.isSensitiveName("AWS_SECRET_ACCESS_KEY"));
        assertTrue(Secrets.isSensitiveName("oauth_token"));
        assertFalse(Secrets.isSensitiveName("username"));
        assertFalse(Secrets.isSensitiveName("author"));
        assertFalse(Secrets.isSensitiveName("cart.size"));
        assertFalse(Secrets.isSensitiveName(null));
    }

    @Test
    void envSecretsAreDetectedByName() {
        java.util.List<String> found = Secrets.detectEnvSecrets(Map.of(
                "E2E_DB_PASSWORD", "hunter2-secret",
                "PLAIN_VAR", "not-a-secret",
                "SHORT_TOKEN", "ab"));
        assertEquals(java.util.List.of("hunter2-secret"), found);
    }

    @Test
    void environmentSecretsAreMasked() {
        // Simulate an env-injected credential end-to-end through mask().
        Secrets.register("envInjectedS3cr3t");
        String text = "config: {\"password\":\"envInjectedS3cr3t\"}";
        String masked = Secrets.mask(text);
        assertFalse(masked.contains("envInjectedS3cr3t"));
        assertTrue(masked.contains("***"));
    }
}
