package dev.e2e.junit;
import dev.e2e.core.*;
/** Optional report adapter, discovered through ServiceLoader or supplied to the extension builder. */
public interface CaseListener extends StepListener, EvidenceSink {
    default void initialized(CaseContext context) throws Exception {}
    default void completed(CaseResult result) throws Exception {}
    @Override default void started(StepDescription step) {}
    @Override default void finished(StepDescription step, Throwable failure) {}
    @Override default void attach(EvidenceDescription evidence) throws Exception {}
}
