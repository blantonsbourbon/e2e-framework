package dev.e2e.core;
/** A reporting adapter consumes already filtered, policy-approved evidence. */
@FunctionalInterface
public interface EvidenceSink {
    void attach(EvidenceDescription evidence) throws Exception;
}
