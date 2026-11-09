package dev.e2e.allure;

import io.qameta.allure.internal.shadowed.jackson.databind.JsonNode;
import io.qameta.allure.internal.shadowed.jackson.databind.ObjectMapper;
import io.qameta.allure.internal.shadowed.jackson.databind.node.ArrayNode;
import io.qameta.allure.internal.shadowed.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Merges per-shard Allure result directories into one results directory that
 * {@code allure generate} (or any standard Allure consumer) can read (A14).
 *
 * <h2>Input layout</h2>
 * Each input directory is one execution shard — typically
 * {@code <results.allure-directory>/<run-uuid>} produced by
 * {@link E2eAllure#shardDirectory}, but any directory containing standard
 * {@code *-result.json}/{@code *-container.json} files works.
 *
 * <h2>Guarantees</h2>
 * <ul>
 *   <li><b>No overwrite / double-count:</b> every result and container is
 *       keyed by its Allure {@code uuid}; a uuid seen in two shards is a hard
 *       error, never a silent overwrite. Result files keep their original
 *       names at the merged root.</li>
 *   <li><b>Attachment references validated:</b> every
 *       {@code attachments[].source} must resolve to a real file inside its
 *       shard; missing references fail the merge instead of producing a
 *       broken report.</li>
 *   <li><b>No attachment collisions:</b> attachment payloads are copied under
 *       {@code <merged>/<shard-name>/<original-source>} and each result's
 *       {@code source} is rewritten accordingly — two shards may legitimately
 *       contain same-named files.</li>
 *   <li><b>Source labels preserved:</b> result JSON is copied verbatim apart
 *       from the attachment-source rewrite, so {@code e2e.node}/
 *       {@code e2e.shard} and every other label/historyId survive the merge.</li>
 * </ul>
 *
 * <h2>Usage</h2>
 * <pre>{@code
 * AllureMerger.MergeResult stats = AllureMerger.merge(
 *         Paths.get("build/allure-results-merged"),
 *         List.of(shardDirWindows, shardDirLinux));
 * // then: allure generate build/allure-results-merged -o build/allure-report
 * }</pre>
 *
 * A {@code main} entry point is provided for CI scripts:
 * {@code java -cp ... dev.e2e.allure.AllureMerger <outDir> <dir> [<dir>...]}.
 */
public final class AllureMerger {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AllureMerger() {
    }

    /** Statistics of a completed merge. */
    public record MergeResult(int testResults, int containers, int attachments,
                              List<String> shards) {
    }

    /**
     * Merges {@code shardDirs} into {@code outputDir}.
     *
     * @param outputDir  directory that will receive the merged results; must
     *                   not exist or be empty, and must not be inside any
     *                   input shard
     * @param shardDirs  one or more shard result directories
     * @throws IllegalArgumentException on invalid arguments
     * @throws IllegalStateException    on duplicate uuids, missing attachment
     *                                   references, or I/O failures
     */
    public static MergeResult merge(Path outputDir, List<Path> shardDirs) {
        if (outputDir == null || shardDirs == null || shardDirs.isEmpty()) {
            throw new IllegalArgumentException(
                    "outputDir and at least one shard dir are required");
        }
        Path out = outputDir.toAbsolutePath().normalize();
        validateOutputDir(out);

        List<Path> shards = shardDirs.stream()
                .map(p -> {
                    if (p == null) {
                        throw new IllegalArgumentException("null shard dir");
                    }
                    Path abs = p.toAbsolutePath().normalize();
                    if (!Files.isDirectory(abs)) {
                        throw new IllegalArgumentException(
                                "shard dir does not exist or is not a directory: " + abs);
                    }
                    if (abs.equals(out) || abs.startsWith(out)) {
                        throw new IllegalArgumentException(
                                "output dir must not be inside a shard dir: " + abs);
                    }
                    return abs;
                })
                .toList();
        if (shards.stream().anyMatch(s -> out.startsWith(s))) {
            throw new IllegalArgumentException(
                    "output dir must not be inside a shard dir: " + out);
        }

        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create output dir " + out, e);
        }

        Map<String, String> seenUuids = new HashMap<>(); // uuid -> origin
        int results = 0;
        int containers = 0;
        int attachments = 0;
        List<String> shardNames = new ArrayList<>();

        for (Path shard : shards) {
            String shardName = shard.getFileName() == null
                    ? shard.toString() : shard.getFileName().toString();
            shardNames.add(shardName);
            List<Path> files;
            try (Stream<Path> stream = Files.list(shard)) {
                files = stream.filter(Files::isRegularFile).sorted().toList();
            } catch (IOException e) {
                throw new UncheckedIOException("cannot list shard dir " + shard, e);
            }

            Set<String> copiedPayloads = new HashSet<>();
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                if (isResultJson(fileName)) {
                    EntityOutcome outcome = mergeEntity(file, shard, shardName,
                            out, seenUuids, copiedPayloads);
                    results += outcome.results;
                    containers += outcome.containers;
                    attachments += outcome.attachments;
                }
            }
            // Non-entity files (executor info, environments.properties,
            // unreferenced payloads): copy verbatim, prefixing on collision.
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                if (isResultJson(fileName)
                        || copiedPayloads.contains(shard.relativize(file).toString())) {
                    continue;
                }
                Path target = uniqueTarget(out, fileName, shardName);
                copy(file, target);
            }
        }
        return new MergeResult(results, containers, attachments, shardNames);
    }

    private record EntityOutcome(int results, int containers, int attachments) {
    }

    /**
     * Merges one {@code *-result.json}/{@code *-container.json}: validates uuid
     * uniqueness, validates + relocates attachment sources, writes the
     * ( minimally modified ) JSON to the merged root.
     */
    private static EntityOutcome mergeEntity(Path file, Path shard, String shardName,
                                             Path out, Map<String, String> seenUuids,
                                             Set<String> copiedPayloads) {
        JsonNode tree;
        try {
            tree = MAPPER.readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot parse " + file, e);
        }
        if (!(tree instanceof ObjectNode entity)) {
            throw new IllegalStateException("result file is not a JSON object: " + file);
        }
        String uuid = entity.path("uuid").asText("");
        if (uuid.isBlank()) {
            throw new IllegalStateException(
                    "result file has no uuid (cannot deduplicate): " + file);
        }
        String previous = seenUuids.putIfAbsent(uuid, file.toString());
        if (previous != null) {
            throw new IllegalStateException(
                    "duplicate Allure uuid '" + uuid + "' in " + file
                            + " and " + previous + " — refusing to double-count");
        }

        // Rewrite attachment sources at EVERY level — case attachments,
        // step attachments (nested arbitrarily deep), BDD and container
        // payloads all reference shard-relative files.
        int[] counts = {0};
        rewriteAttachmentSources(entity, shard, shardName, out, file,
                copiedPayloads, counts);
        int attachments = counts[0];

        Path target = out.resolve(file.getFileName().toString());
        try {
            MAPPER.writerWithDefaultPrettyPrinter()
                    .writeValue(target.toFile(), entity);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write merged result " + target, e);
        }
        boolean isResult = file.getFileName().toString().endsWith("-result.json");
        return new EntityOutcome(isResult ? 1 : 0, isResult ? 0 : 1, attachments);
    }

    /**
     * Depth-first walk of one result/container JSON: every {@code attachments}
     * array element's {@code source} is validated against the shard and
     * rewritten to its merged location.
     */
    private static void rewriteAttachmentSources(JsonNode node, Path shard,
                                                 String shardName, Path out,
                                                 Path owner, Set<String> copiedPayloads,
                                                 int[] count) {
        if (node instanceof ObjectNode object) {
            JsonNode attachments = object.get("attachments");
            if (attachments instanceof ArrayNode array) {
                for (JsonNode att : array) {
                    if (att instanceof ObjectNode attObj) {
                        rewriteSource(attObj, shard, shardName, out, owner,
                                copiedPayloads, count);
                    }
                }
            }
            object.fields().forEachRemaining(e ->
                    rewriteAttachmentSources(e.getValue(), shard, shardName,
                            out, owner, copiedPayloads, count));
        } else if (node instanceof ArrayNode array) {
            for (JsonNode element : array) {
                rewriteAttachmentSources(element, shard, shardName, out,
                        owner, copiedPayloads, count);
            }
        }
    }

    private static void rewriteSource(ObjectNode attachment, Path shard,
                                      String shardName, Path out, Path owner,
                                      Set<String> copiedPayloads, int[] count) {
        String source = attachment.path("source").asText("");
        if (source.isBlank()) {
            return;
        }
        Path payload = resolvePayload(shard, source, owner);
        // Attachments live under <out>/<shard>/<original-source>: collision-
        // proof by construction and keeps shard provenance.
        String newSource = shardName + "/" + normalizeSource(source);
        Path target = out.resolve(newSource);
        try {
            Files.createDirectories(target.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "cannot create attachment dir for " + target, e);
        }
        copy(payload, target);
        copiedPayloads.add(shard.relativize(payload).toString());
        attachment.put("source", newSource);
        count[0]++;
    }

    /** Resolves an attachment source inside its shard; fails when absent. */
    private static Path resolvePayload(Path shard, String source, Path owner) {
        Path resolved = shard.resolve(source).normalize();
        if (!resolved.startsWith(shard) || !Files.isRegularFile(resolved)) {
            throw new IllegalStateException(
                    "attachment '" + source + "' referenced by " + owner
                            + " does not exist in shard " + shard);
        }
        return resolved;
    }

    private static String normalizeSource(String source) {
        String s = source.replace('\\', '/');
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        return s;
    }

    /** Output name that cannot collide: falls back to numbered shard-prefixed names. */
    private static Path uniqueTarget(Path out, String fileName, String shardName) {
        Path target = out.resolve(fileName);
        if (!Files.exists(target)) {
            return target;
        }
        for (int i = 1; ; i++) {
            target = out.resolve(shardName + "-" + i + "-" + fileName);
            if (!Files.exists(target)) {
                return target;
            }
        }
    }

    private static boolean isResultJson(String fileName) {
        return fileName.endsWith("-result.json") || fileName.endsWith("-container.json");
    }

    private static void copy(Path from, Path to) {
        try {
            Files.createDirectories(to.getParent());
            Files.copy(from, to,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot copy " + from + " to " + to, e);
        }
    }

    private static void validateOutputDir(Path out) {
        if (Files.exists(out) && (!Files.isDirectory(out)
                || isNonEmpty(out))) {
            throw new IllegalArgumentException(
                    "output dir must not exist or must be empty: " + out);
        }
    }

    private static boolean isNonEmpty(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.findAny().isPresent();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot inspect " + dir, e);
        }
    }

    /**
     * CLI entry point for CI scripts:
     * {@code AllureMerger <outputDir> <shardDir> [<shardDir>...]}.
     * Exit code 0 on success, 1 on any merge error.
     */
    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: AllureMerger <outputDir> <shardDir> [<shardDir>...]");
            System.exit(2);
        }
        try {
            List<Path> shards = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                shards.add(Paths.get(args[i]));
            }
            MergeResult result = merge(Paths.get(args[0]), shards);
            System.out.printf(
                    "merged %d shards -> %s (%d test results, %d containers, "
                            + "%d attachments)%n",
                    result.shards().size(), args[0], result.testResults(),
                    result.containers(), result.attachments());
        } catch (RuntimeException e) {
            System.err.println("allure merge failed: " + e.getMessage());
            System.exit(1);
        }
    }
}
