package dev.e2e.allure;

import io.qameta.allure.internal.shadowed.jackson.databind.JsonNode;
import io.qameta.allure.internal.shadowed.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Test-side reader for raw Allure result files. Uses the Jackson copy shaded
 * inside {@code allure-java-commons} — the same mapper the adapter itself
 * uses to write the files, so parsing is faithful to the on-disk format.
 */
final class AllureResultFiles {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AllureResultFiles() {
    }

    record ResultFile(Path path, JsonNode json) {
    }

    /** All {@code *-result.json} files directly inside {@code dir}. */
    static List<ResultFile> resultFiles(Path dir) {
        List<ResultFile> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith("-result.json"))
                    .sorted()
                    .forEach(p -> out.add(new ResultFile(p, parse(p))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /**
     * Result files for the given E2E case id. Matches the {@code case.id}
     * label the framework reporter adds; falls back to the Allure test name
     * ({@code methodName()} for plain JUnit display names).
     */
    static List<ResultFile> named(Path dir, String caseId) {
        return resultFiles(dir).stream()
                .filter(r -> caseId.equals(caseIdOf(r.json()))
                        || (caseId + "()").equals(r.json().path("name").asText()))
                .toList();
    }

    static String caseIdOf(JsonNode json) {
        for (JsonNode label : json.path("labels")) {
            if ("case.id".equals(label.path("name").asText())) {
                return label.path("value").asText();
            }
        }
        return null;
    }

    static Optional<ResultFile> only(Path dir, String name) {
        List<ResultFile> matches = named(dir, name);
        if (matches.size() != 1) {
            throw new AssertionError("expected exactly 1 Allure result for case '"
                    + name + "' in " + dir + ", found " + matches.size()
                    + ": " + resultFiles(dir).stream()
                            .map(r -> caseIdOf(r.json()) + " (" + r.json().path("name").asText() + ")")
                            .toList());
        }
        return Optional.of(matches.get(0));
    }

    /** Asserts every attachment source referenced by the result exists on disk. */
    static void assertAttachmentsPresent(ResultFile result) {
        for (JsonNode attachment : result.json().path("attachments")) {
            String source = attachment.path("source").asText();
            Path file = result.path().getParent().resolve(source);
            if (!Files.exists(file)) {
                throw new AssertionError("attachment file missing for result "
                        + result.path() + ": " + file);
            }
        }
    }

    private static JsonNode parse(Path file) {
        try {
            return MAPPER.readTree(file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot parse " + file, e);
        }
    }
}
