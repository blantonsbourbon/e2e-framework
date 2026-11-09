package dev.e2e.allure;

import com.fasterxml.jackson.databind.*;
import dev.e2e.core.*;
import dev.e2e.junit.*;
import io.qameta.allure.Allure;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class PrivacyAcceptanceTest {
    @TempDir Path output;
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"body", "initialization", "cleanup"})
    void envSecretNeverReachesRawArtifactsOrFrameworkExceptionRenderingButOriginalCauseRemainsInMemory(String scenario) throws Exception {
        String secret = "ticket14-secret-" + UUID.randomUUID();
        Path archive = output.resolve("archive");
        Path processLog = output.resolve("framework.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-De2e.results.directory=" + archive, "-De2e.sensitive.environment=TICKET14_PASSWORD",
            "-De2e.sensitive.parameters=password", "-cp", System.getProperty("java.class.path"), Producer.class.getName(), scenario);
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(processLog.toFile());
        builder.environment().put("TICKET14_PASSWORD", secret);
        var process = builder.start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), Files.readString(processLog));
        assertFalse(Files.readString(processLog).toLowerCase(Locale.ROOT).contains(secret.toLowerCase(Locale.ROOT)), "JUnit/Gradle exception rendering must be safe");
        List<Path> files;
        try (var walk = Files.walk(archive)) { files = walk.filter(Files::isRegularFile).toList(); }
        assertTrue(files.stream().anyMatch(path -> path.toString().endsWith("-result.json")));
        for (var file : files) assertFalse(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(secret.toLowerCase(Locale.ROOT)), file.toString());
        JsonNode result = new ObjectMapper().readTree(files.stream().filter(path -> path.toString().endsWith("-result.json")).findFirst().orElseThrow().toFile());
        assertEquals(scenario.equals("body") ? "failed" : "broken", result.path("status").asText());
        assertTrue(result.toString().contains("[REDACTED]"));
        assertFalse(result.toString().contains("HIDDEN-RAW"));
        assertFalse(result.toString().contains("MASKED-RAW"));
        if (!scenario.equals("initialization")) assertTrue(result.path("attachments").size() >= 1, "redacted useful diagnostics must remain");
        assertTrue(files.stream().noneMatch(path -> path.toString().endsWith(".png")), "sensitive opaque media must never be persisted");
    }
    public static class Producer {
        public static void main(String[] args) {
            Sensitive.scenario = args[0];
            if (args[0].equals("initialization")) System.setProperty("e2e.web.browser", System.getenv("TICKET14_PASSWORD"));
            var summary = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(Sensitive.class)).build(), summary);
            summary.getSummary().printFailuresTo(new PrintWriter(System.out, true));
            if (summary.getSummary().getTestsFailedCount() != 1 || Sensitive.original == null ||
                !Sensitive.original.failure().getCause().getMessage().toLowerCase(Locale.ROOT).contains(System.getenv("TICKET14_PASSWORD").toLowerCase(Locale.ROOT))) System.exit(2);
        }
    }
    public static class Sensitive {
        static CaseResult original;
        static String scenario;
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(new CaseListener() {
            public void completed(CaseResult result) { original = result; }
        }).build();
        @BeforeEach void before() { Allure.step("fixture " + System.getenv("TICKET14_PASSWORD")); }
        @Test @CaseId("PRIVACY-CASE") void failure(CaseContext context) throws Exception {
            String secret = System.getenv("TICKET14_PASSWORD");
            Allure.parameter("password", secret);
            Allure.parameter("hidden", "HIDDEN-RAW", io.qameta.allure.model.Parameter.Mode.HIDDEN);
            Allure.parameter("masked", "MASKED-RAW", io.qameta.allure.model.Parameter.Mode.MASKED);
            Allure.parameter("public", "safe useful diagnostic");
            Allure.label("free-label", secret);
            Allure.link("link " + secret, "https://example.test/?token=" + secret);
            Allure.description("description " + secret);
            Allure.addAttachment("runtime " + secret, "text/plain", "raw runtime " + secret, ".txt");
            Allure.addAttachment("unsafe image", "image/png", new ByteArrayInputStream(("PNG:" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8)), ".png");
            Path source = Files.createTempFile("e2e-consumer-", ".txt");
            try {
                Files.writeString(source, "producer evidence " + secret);
                context.evidence(new EvidenceDescription("evidence " + secret, "text/plain", "txt", source, null, Map.of()));
            } finally { Files.deleteIfExists(source); }
            context.scope().registerResource(new ResourceRegistration("broken cleanup", Ownership.FRAMEWORK_OWNED,
                budget -> { throw new IllegalArgumentException("cleanup " + secret); }));
            context.step("nested " + secret, () -> {
                Allure.step("runtime step " + secret, step -> { step.parameter("password", secret); });
                if (!scenario.equals("cleanup")) throw new AssertionError("assertion " + secret, new IllegalStateException("cause " + secret));
            });
        }
    }
}
