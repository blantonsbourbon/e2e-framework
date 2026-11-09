package dev.e2e.core;
/**
 * A reporting adapter synchronously consumes already filtered, policy-approved evidence.
 * Copy or transform bytes before returning; producer staging paths may then be deleted.
 */
@FunctionalInterface
public interface EvidenceSink {
    void attach(EvidenceDescription evidence) throws Exception;
}
