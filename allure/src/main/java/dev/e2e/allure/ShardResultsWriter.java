package dev.e2e.allure;

import io.qameta.allure.AllureResultsWriter;
import io.qameta.allure.FileSystemResultsWriter;
import io.qameta.allure.model.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Routes the official lifecycle output, including containers, into isolated shard directories. */
final class ShardResultsWriter implements AllureResultsWriter {
    static final String RUN_ID = UUID.fromString(System.getProperty("e2e.allure.run.id", UUID.randomUUID().toString())).toString();
    private static final String DEFAULT_SHARD = UUID.randomUUID().toString();
    private static final Map<String, Set<Path>> DIRECTORIES = new ConcurrentHashMap<>();
    private static final Map<String, Path> ATTACHMENTS = new ConcurrentHashMap<>();
    static void clear() { DIRECTORIES.clear(); ATTACHMENTS.clear(); }
    static Path defaultBase() { return Path.of(System.getProperty("e2e.results.directory", System.getenv().getOrDefault("E2E_RESULTS_DIRECTORY", "build/allure-results"))); }
    static String shard() {
        String shard = System.getProperty("e2e.allure.shard", DEFAULT_SHARD);
        if (!shard.matches("[A-Za-z0-9._-]+") || shard.equals(".") || shard.equals(".."))
            throw new IllegalArgumentException("e2e.allure.shard must be a simple directory name");
        return shard;
    }
    static Path directory(Path base, String shard) { return base.toAbsolutePath().resolve(RUN_ID).resolve(shard); }
    static Path defaultDirectory() { return directory(defaultBase(), shard()); }
    static void associate(String uuid, Path directory) { DIRECTORIES.put(uuid, Set.of(directory)); }
    @Override public void write(TestResult result) {
        var state = AllureCaseListener.STATES.remove(result.getUuid());
        Path directory = state == null ? defaultDirectory() : state.directory;
        if (state != null) state.apply(result); // Official adapter has now finalized its own status.
        associate(result.getUuid(), directory);
        copyAttachments(result.getAttachments(), result.getSteps(), directory);
        new FileSystemResultsWriter(directory).write(result);
    }
    @Override public void write(TestResultContainer container) {
        var grouped = new LinkedHashMap<Path, List<String>>();
        for (var child : container.getChildren()) {
            for (var directory : DIRECTORIES.getOrDefault(child, Set.of(defaultDirectory())))
                grouped.computeIfAbsent(directory, ignored -> new ArrayList<>()).add(child);
        }
        if (grouped.isEmpty()) grouped.put(defaultDirectory(), List.of());
        DIRECTORIES.put(container.getUuid(), Set.copyOf(grouped.keySet()));
        grouped.forEach((directory, children) -> {
            var copy = new TestResultContainer()
                .setUuid(grouped.size() > 1 ? UUID.randomUUID().toString() : container.getUuid())
                .setName(container.getName())
                .setDescription(container.getDescription()).setDescriptionHtml(container.getDescriptionHtml())
                .setStart(container.getStart()).setStop(container.getStop()).setChildren(children)
                .setBefores(container.getBefores()).setAfters(container.getAfters()).setLinks(container.getLinks());
            for (var fixture : copy.getBefores()) copyAttachments(fixture.getAttachments(), fixture.getSteps(), directory);
            for (var fixture : copy.getAfters()) copyAttachments(fixture.getAttachments(), fixture.getSteps(), directory);
            new FileSystemResultsWriter(directory).write(copy);
        });
    }
    @Override public void write(String source, InputStream attachment) {
        Path directory = AllureCaseListener.currentDirectory();
        new FileSystemResultsWriter(directory).write(source, attachment);
        ATTACHMENTS.put(source, directory);
    }
    private static void copyAttachments(List<Attachment> attachments, List<StepResult> steps, Path directory) {
        for (var attachment : attachments) {
            Path original = ATTACHMENTS.get(attachment.getSource());
            if (original != null && !original.equals(directory)) {
                try {
                    Files.createDirectories(directory);
                    Files.copy(original.resolve(attachment.getSource()), directory.resolve(attachment.getSource()), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException failure) { throw new UncheckedIOException("Cannot route Allure attachment", failure); }
            }
        }
        for (var step : steps) copyAttachments(step.getAttachments(), step.getSteps(), directory);
    }
}
