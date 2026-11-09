package dev.e2e.allure;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Validates and combines a fixed set of closed Allure shards, retaining every distinct attempt. */
public final class ResultShardMerger {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private ResultShardMerger() {}

    /** Counts of unique records and referenced attachments in the published output. */
    public record MergeResult(Path outputDirectory, int resultCount, int containerCount, int attachmentCount) {}

    /**
     * Merges closed shards into a new, non-overlapping output directory. Input files are never changed.
     * Identical UUID/content and attachment name/bytes are deduplicated; conflicts fail with IOException.
     * Only result/container records and their referenced attachments are copied. Shard-wide metadata and
     * history are ignored: the aggregation owner supplies common report metadata/history after merging.
     * Symbolic links, unsafe attachment paths, missing files and unresolved/cyclic children are rejected.
     * Validation and staging complete before the output directory is published. Callers must keep inputs
     * closed and must not concurrently write the output location during this operation.
     */
    public static MergeResult merge(List<Path> shards, Path output) throws IOException {
        Objects.requireNonNull(shards, "shards");
        Path destination = Objects.requireNonNull(output, "output").toAbsolutePath().normalize();
        rejectSymlinks(destination);
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) throw invalid("Output already exists: " + destination);
        if (shards.isEmpty()) throw invalid("No Allure shards supplied");
        Map<String, Record> records = new LinkedHashMap<>();
        Map<String, AttachmentFile> attachments = new LinkedHashMap<>();
        for (Path supplied : List.copyOf(shards)) {
            Path shard = supplied.toAbsolutePath().normalize();
            rejectSymlinks(shard);
            if (!Files.isDirectory(shard, LinkOption.NOFOLLOW_LINKS)) throw invalid("Shard is not a directory: " + shard);
            if (destination.startsWith(shard) || shard.startsWith(destination)) throw invalid("Output and shard overlap: " + shard);
            try (var files = Files.list(shard)) {
                for (Path file : files.sorted().toList()) {
                    String name = file.getFileName().toString();
                    boolean result = name.endsWith("-result.json");
                    if (!result && !name.endsWith("-container.json")) continue;
                    regularFile(file);
                    JsonNode json = JSON.readTree(file.toFile());
                    if (json == null || !json.isObject()) throw invalid("Allure record must be an object: " + file);
                    String uuid = uuid(json.path("uuid"));
                    Record record = new Record(uuid, result, json);
                    Record previous = records.putIfAbsent(uuid, record);
                    if (previous != null && (previous.result() != result || !previous.json().equals(json)))
                        throw invalid("Conflicting Allure UUID: " + uuid);
                    collectAttachments(json, shard, attachments);
                    if (!result) {
                        for (JsonNode fixture : array(json, "befores")) collectAttachments(fixture, shard, attachments);
                        for (JsonNode fixture : array(json, "afters")) collectAttachments(fixture, shard, attachments);
                    }
                }
            }
        }
        int resultCount = (int) records.values().stream().filter(Record::result).count();
        if (resultCount == 0) throw invalid("No Allure test results in supplied shards");
        validateChildren(records);
        // Reject file/directory collisions as well as identical record and attachment output paths.
        Set<String> outputFiles = new HashSet<>(attachments.keySet());
        for (Record record : records.values()) {
            if (!outputFiles.add(record.filename())) throw invalid("Record/attachment filename collision: " + record.filename());
        }
        for (String filename : outputFiles) {
            Path parent = Path.of(filename).getParent();
            while (parent != null) {
                if (outputFiles.contains(parent.toString().replace('\\', '/'))) throw invalid("File/directory collision: " + filename);
                parent = parent.getParent();
            }
        }
        Files.createDirectories(destination.getParent());
        Path staging = Files.createTempDirectory(destination.getParent(), ".merging-");
        try {
            for (Record record : records.values()) JSON.writeValue(staging.resolve(record.filename()).toFile(), record.json());
            for (var entry : attachments.entrySet()) {
                Path copy = staging.resolve(entry.getKey());
                Files.createDirectories(copy.getParent());
                regularFile(entry.getValue().path());
                Files.copy(entry.getValue().path(), copy);
                if (!Arrays.equals(entry.getValue().digest(), digest(copy))) throw invalid("Attachment changed while merging: " + entry.getKey());
            }
            // Validate every staged reference again before publication.
            Map<String, AttachmentFile> stagedAttachments = new LinkedHashMap<>();
            for (Record record : records.values()) {
                collectAttachments(record.json(), staging, stagedAttachments);
                if (!record.result()) {
                    for (JsonNode fixture : array(record.json(), "befores")) collectAttachments(fixture, staging, stagedAttachments);
                    for (JsonNode fixture : array(record.json(), "afters")) collectAttachments(fixture, staging, stagedAttachments);
                }
            }
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) throw invalid("Output already exists: " + destination);
            try { Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(staging, destination); }
            return new MergeResult(destination, resultCount, records.size() - resultCount, attachments.size());
        } finally {
            if (Files.exists(staging)) {
                try (var paths = Files.walk(staging)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    /** CLI arguments: OUTPUT_DIRECTORY SHARD_DIRECTORY [SHARD_DIRECTORY ...]. Failures exit nonzero. */
    public static void main(String[] args) throws IOException {
        if (args.length < 2) throw new IllegalArgumentException("Usage: ResultShardMerger OUTPUT_DIRECTORY SHARD_DIRECTORY...");
        MergeResult result = merge(Arrays.stream(args).skip(1).map(Path::of).toList(), Path.of(args[0]));
        System.out.println("Merged " + result.resultCount() + " results, " + result.containerCount()
            + " containers and " + result.attachmentCount() + " attachments into " + result.outputDirectory());
    }

    private record Record(String uuid, boolean result, JsonNode json) {
        String filename() { return uuid + (result ? "-result.json" : "-container.json"); }
    }
    private record AttachmentFile(Path path, byte[] digest) {}

    private static void collectAttachments(JsonNode node, Path shard, Map<String, AttachmentFile> attachments) throws IOException {
        if (!node.isObject()) throw invalid("Allure step/fixture must be an object");
        for (JsonNode attachment : array(node, "attachments")) {
            JsonNode sourceNode = attachment.path("source");
            if (!sourceNode.isTextual()) throw invalid("Attachment source must be text");
            String source = sourceNode.textValue();
            if (source.isBlank() || source.indexOf('\\') >= 0 || source.indexOf(':') >= 0 || source.indexOf('\0') >= 0
                    || source.startsWith("/") || Arrays.stream(source.split("/", -1)).anyMatch(p -> p.isEmpty() || p.equals(".") || p.equals("..")))
                throw invalid("Unsafe attachment source: " + source);
            Path file = shard.resolve(source);
            regularFile(file);
            AttachmentFile current = new AttachmentFile(file, digest(file));
            AttachmentFile previous = attachments.putIfAbsent(source, current);
            if (previous != null && !Arrays.equals(previous.digest(), current.digest()))
                throw invalid("Conflicting attachment bytes: " + source);
        }
        for (JsonNode step : array(node, "steps")) collectAttachments(step, shard, attachments);
    }

    private static Iterable<JsonNode> array(JsonNode node, String field) throws IOException {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return List.of();
        if (!value.isArray()) throw invalid("Allure " + field + " must be an array");
        return value;
    }

    private static String uuid(JsonNode value) throws IOException {
        if (!value.isTextual() || !value.textValue().matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw invalid("Missing or malformed Allure UUID");
        return value.textValue();
    }

    private static void validateChildren(Map<String, Record> records) throws IOException {
        Set<String> complete = new HashSet<>();
        for (Record record : records.values()) visit(record, records, new HashSet<>(), complete);
    }

    private static void visit(Record record, Map<String, Record> records, Set<String> active, Set<String> complete) throws IOException {
        if (record.result() || complete.contains(record.uuid())) return;
        if (!active.add(record.uuid())) throw invalid("Cyclic Allure container children: " + record.uuid());
        for (JsonNode child : array(record.json(), "children")) {
            String id = uuid(child);
            Record target = records.get(id);
            if (target == null) throw invalid("Unresolved Allure container child: " + id);
            visit(target, records, active, complete);
        }
        active.remove(record.uuid());
        complete.add(record.uuid());
    }

    private static void regularFile(Path path) throws IOException {
        rejectSymlinks(path);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw invalid("Missing or non-regular Allure file: " + path);
    }

    private static void rejectSymlinks(Path path) throws IOException {
        Path current = path.getRoot();
        for (Path part : path) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw invalid("Symbolic links are not allowed in Allure paths: " + current);
        }
    }

    private static byte[] digest(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(file)) {
                byte[] bytes = new byte[8192];
                int count;
                while ((count = input.read(bytes)) != -1) digest.update(bytes, 0, count);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 is required by Java", impossible); }
    }

    private static IOException invalid(String message) { return new IOException(message); }
}
