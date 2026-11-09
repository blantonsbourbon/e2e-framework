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
    @org.junit.jupiter.params.provider.ValueSource(strings={"body", "initialization", "cleanup", "override-initialization", "environment-initialization"})
    void envSecretNeverReachesRawArtifactsOrFrameworkExceptionRenderingButOriginalCauseRemainsInMemory(String scenario) throws Exception {
        String secret = "ticket14-secret-" + UUID.randomUUID();
        Path archive = output.resolve("archive");
        Path processLog = output.resolve("framework.log");
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-De2e.results.directory=" + archive, "-De2e.sensitive.environment=TICKET14_PASSWORD",
            "-De2e.sensitive.parameters=password", "-cp", System.getProperty("java.class.path"), Producer.class.getName(), scenario));
        if (!scenario.equals("initialization") && scenario.endsWith("initialization"))
            command.remove("-De2e.sensitive.environment=TICKET14_PASSWORD");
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
        if (!scenario.endsWith("initialization")) assertTrue(result.path("attachments").size() >= 1, "redacted useful diagnostics must remain");
        assertTrue(files.stream().noneMatch(path -> path.toString().endsWith(".png")), "sensitive opaque media must never be persisted");
    }
    public static class Producer {
        public static void main(String[] args) {
            Sensitive.scenario = args[0];
            if (args[0].equals("initialization")) System.setProperty("e2e.web.browser", System.getenv("TICKET14_PASSWORD"));
            var summary = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(switch (args[0]) {
                case "override-initialization" -> OverrideInitialization.class;
                case "environment-initialization" -> EnvironmentInitialization.class;
                default -> Sensitive.class;
            })).build(), summary);
            summary.getSummary().printFailuresTo(new PrintWriter(System.out, true));
            if (summary.getSummary().getTestsFailedCount() != 1 || Sensitive.original == null ||
                !Sensitive.original.failure().getCause().getMessage().toLowerCase(Locale.ROOT).contains(System.getenv("TICKET14_PASSWORD").toLowerCase(Locale.ROOT))) System.exit(2);
        }
    }
    private static E2eExtension initializationExtension(boolean override) {
        var settings = Map.<String,Object>of("sensitive.environment", List.of("TICKET14_PASSWORD"),
            "web.browser", System.getenv("TICKET14_PASSWORD"));
        var builder = E2eExtension.builder().listener(new CaseListener() {
            @Override public void completed(CaseResult result) { Sensitive.original = result; }
        });
        if (override) return builder.overrides(settings).build();
        // Exercise the documented properties-file path, not only an already constructed map.
        try {
            Path source = Files.createTempFile("e2e-initialization-environment-", ".properties");
            try {
                var properties = new Properties();
                properties.setProperty("sensitive.environment", "TICKET14_PASSWORD");
                properties.setProperty("web.browser", System.getenv("TICKET14_PASSWORD"));
                try (var writer = Files.newBufferedWriter(source)) { properties.store(writer, "initialization privacy fixture"); }
                return builder.environmentConfig(CaseConfig.load(source)).build();
            } finally { Files.deleteIfExists(source); }
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    public static class OverrideInitialization {
        @RegisterExtension static E2eExtension e2e = initializationExtension(true);
        @Test void neverRuns() { fail("invalid configuration must stop initialization"); }
    }
    public static class EnvironmentInitialization {
        @RegisterExtension static E2eExtension e2e = initializationExtension(false);
        @Test void neverRuns() { fail("invalid configuration must stop initialization"); }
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
            context.scope().recordRuntimeFact("driver.version", secret);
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
