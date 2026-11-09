package dev.e2e.core;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
/** A materialized attachment. A null stepId associates it with the case. */
public record EvidenceDescription(String name, String mediaType, String extension, Path path,
                                  String stepId, Map<String,String> metadata) {
    public EvidenceDescription {
        if (Objects.requireNonNull(name).isBlank() || Objects.requireNonNull(mediaType).isBlank())
            throw new IllegalArgumentException("Evidence name and media type must be nonblank");
        Objects.requireNonNull(extension); Objects.requireNonNull(path);
        metadata = Map.copyOf(metadata);
    }
}
