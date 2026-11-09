package dev.e2e.allure;

import com.fasterxml.jackson.databind.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class RetryReportAcceptanceTest {
    @TempDir Path output;
    static Path results;
    static String browser;
    static String target;
    static final ObjectMapper JSON = new ObjectMapper();
    @Test void officialAllureRetainsEachAttemptAndHtmlGroupsRetriesWithinBrowserDimensions() throws Exception {
        results = output.resolve("raw"); target = "web";
        for (String engine : List.of("chromium", "firefox")) {
            browser = engine;
            assertTrue(JUnitLauncher.builder().selectors(selectClass(RetryCases.class)).retries(1).build().execute().successful());
        }
        var raw = raw();
        assertEquals(6, raw.size());
        assertEquals(6, raw.stream().map(node -> node.path("uuid").asText()).distinct().count());
        assertEquals(6, raw.stream().map(node -> label(node, "executionId")).distinct().count());
        var beta = raw.stream().filter(node -> label(node, "parameterKey").equals("beta")).toList();
        assertEquals(4, beta.size());
        assertEquals(2, beta.stream().map(node -> node.path("historyId").asText()).distinct().count());
        for (String engine : List.of("CHROMIUM", "FIREFOX")) {
            var attempts = beta.stream().filter(node -> label(node, "browser").equals(engine)).toList();
            assertEquals(Set.of("1", "2"), new HashSet<>(attempts.stream().map(node -> label(node, "attempt")).toList()));
            assertEquals(Set.of("failed", "passed"), new HashSet<>(attempts.stream().map(node -> node.path("status").asText()).toList()));
            assertEquals(1, attempts.stream().map(node -> node.path("historyId").asText()).distinct().count());
        }
        Path cli = Path.of(Objects.requireNonNull(System.getProperty("e2e.allure.cli.home"), "Pinned CLI required"));
        Path html = output.resolve("html");
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
            cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"), "io.qameta.allure.CommandLine",
            "generate", "--clean", "--output", html.toString()));
        try (var files = Files.walk(results)) { files.filter(path -> path.toString().endsWith("-result.json")).map(Path::getParent).distinct().forEach(path -> command.add(path.toString())); }
        Path log = output.resolve("html.log");
        var processBuilder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        processBuilder.environment().put("APP_HOME", cli.toString());
        var process = processBuilder.start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("HTML generation timed out"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
        assertTrue(Files.isRegularFile(html.resolve("index.html")));
        assertEquals(4, JSON.readTree(html.resolve("widgets/summary.json").toFile()).path("statistic").path("total").asInt());
        try (var cases = Files.list(html.resolve("data/test-cases"))) {
            var attempts = cases.filter(path -> path.toString().endsWith(".json")).toList();
            assertEquals(6, attempts.size(), "HTML retains the two original failures as retry records");
        }
    }
    @Test void normalizedOperatingSystemSeparatesMatrixCasesAndDesktopIgnoresBrowser() throws Exception {
        results = output.resolve("identity"); target = "desktop";
        String original = System.getProperty("os.name");
        try {
            for (String os : List.of("Linux", "linux", "Windows 11")) {
                System.setProperty("os.name", os);
                for (String engine : List.of("chromium", "firefox")) {
                    browser = engine;
                    assertFalse(JUnitLauncher.builder().selectors(selectClass(IdentityCase.class)).build().execute().successful(), "unavailable Desktop preflight remains a failure");
                }
            }
        } finally { System.setProperty("os.name", original); }
        var raw = raw();
        assertEquals(6, raw.size());
        assertEquals(Set.of("none"), new HashSet<>(raw.stream().map(node -> label(node, "browser")).toList()));
        assertEquals(Set.of("linux", "windows"), new HashSet<>(raw.stream().map(node -> label(node, "os")).toList()));
        assertEquals(2, raw.stream().map(node -> node.path("historyId").asText()).distinct().count());
    }
    public static class RetryCases {
        @RegisterExtension E2eExtension e2e = E2eExtension.builder().overrides(Map.of("results.directory", results, "web.browser", browser)).build();
        @ParameterizedTest(name="{0}") @ValueSource(strings={"alpha", "beta"}) @CaseId("RETRY-IDENTITY")
        void customer(String key, CaseContext context) { if (key.equals("beta") && context.scope().attempt() == 1) throw new AssertionError("original first attempt"); }
    }
    public static class IdentityCase {
        @RegisterExtension E2eExtension e2e = E2eExtension.builder().overrides(Map.of("results.directory", results, "run.target", target, "web.browser", browser)).build();
        @Test @CaseId("OS-IDENTITY") void selected(CaseContext context) {}
    }
    List<JsonNode> raw() throws Exception {
        var nodes = new ArrayList<JsonNode>();
        try (var files = Files.walk(results)) { for (Path file : files.filter(path -> path.toString().endsWith("-result.json")).toList()) nodes.add(JSON.readTree(file.toFile())); }
        return nodes;
    }
    static String label(JsonNode node, String key) { for (var label : node.path("labels")) if (label.path("name").asText().equals(key)) return label.path("value").asText(); return ""; }
}
