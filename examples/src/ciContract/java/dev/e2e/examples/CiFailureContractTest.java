package dev.e2e.examples;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseId;
import dev.e2e.junit.E2eExtension;
import io.qameta.allure.Allure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Consumer process boundary: failing execution remains nonzero and independently reportable. */
class CiFailureContractTest {
    @Test
    void failedSelectedSuiteExitsNonzeroAndStillGeneratesHtml() throws Exception {
        Path root = root().resolve("failed-" + UUID.randomUUID());
        Path results = root.resolve("results");
        Path log = root.resolve("launcher.log");
        int exit = launch(results, log, "--class", FailingCase.class.getName());
        assertNotEquals(0, exit, "A selected assertion failure must fail the process");
        List<Path> raw;
        try (var files = Files.walk(results)) {
            raw = files.filter(p -> p.toString().endsWith("-result.json")).toList();
        }
        assertEquals(1, raw.size(), Files.readString(log));
        var result = new ObjectMapper().readTree(raw.get(0).toFile());
        assertEquals("failed", result.path("status").asText());
        assertTrue(result.path("statusDetails").path("message").asText().contains("CI expected selected failure"));
        assertEquals(1, result.path("attachments").size());
        var attachment = raw.get(0).getParent().resolve(result.path("attachments").get(0).path("source").asText());
        assertEquals("failure evidence remains available", Files.readString(attachment));

        Path cli = Path.of(System.getProperty("e2e.allure.cli.home"));
        Path report = root.resolve("html");
        var command = javaCommand();
        command.addAll(List.of("-cp", cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"),
                "io.qameta.allure.CommandLine", "generate", "--clean", "--output", report.toString(),
                raw.get(0).getParent().toString()));
        var builder = new ProcessBuilder(command);
        builder.environment().put("APP_HOME", cli.toString());
        assertEquals(0, run(builder, root.resolve("report.log")), "Failed tests must remain independently reportable");
        assertTrue(Files.isRegularFile(report.resolve("index.html")));
        var statistic = new ObjectMapper().readTree(report.resolve("widgets/summary.json").toFile()).path("statistic");
        assertEquals(1, statistic.path("total").asInt());
        assertEquals(1, statistic.path("failed").asInt());
    }

    @Test
    void filterSelectingZeroCasesExitsNonzero() throws Exception {
        Path root = root().resolve("empty-" + UUID.randomUUID());
        Path log = root.resolve("launcher.log");
        assertNotEquals(0, launch(root.resolve("results"), log, "--class", FailingCase.class.getName(),
                "--tag", "ci-contract-absent"));
        assertTrue(Files.readString(log).toLowerCase(java.util.Locale.ROOT).contains("zero selected cases"),
                "Selection failure must explain itself: " + Files.readString(log));
        if (Files.exists(root.resolve("results"))) {
            try (var files = Files.walk(root.resolve("results"))) {
                assertEquals(0, files.filter(p -> p.toString().endsWith("-result.json")).count());
            }
        }
    }

    private static Path root() {
        return Path.of(System.getProperty("e2e.results.directory", "build/allure-results"))
                .resolve("ci-contract").toAbsolutePath();
    }
    private static int launch(Path results, Path log, String... selection) throws Exception {
        var command = javaCommand();
        command.addAll(List.of("-De2e.results.directory=" + results, "-cp",
                System.getProperty("e2e.ci.classpath", System.getProperty("java.class.path")),
                "dev.e2e.junit.JUnitLauncher"));
        command.addAll(List.of(selection));
        return run(new ProcessBuilder(command), log);
    }
    private static ArrayList<String> javaCommand() {
        return new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
    }
    private static int run(ProcessBuilder builder, Path log) throws Exception {
        Files.createDirectories(log.getParent());
        var process = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
            fail("Consumer process exceeded deadline; inspect " + log);
        }
        return process.exitValue();
    }

    @ExtendWith(E2eExtension.class)
    public static class FailingCase {
        @Test @CaseId("CI-EXPECTED-FAILURE")
        void selectedFailure(CaseContext context) {
            Allure.addAttachment("CI failure evidence", "text/plain", "failure evidence remains available", ".txt");
            fail("CI expected selected failure");
        }
    }
}
