package dev.e2e.junit;
import dev.e2e.core.CaseConfig;
import java.util.UUID;
/** Final result. Config is null only when configuration resolution itself failed. */
public record CaseResult(String caseId, String parameterKey, int attempt, UUID executionId,
                         CaseConfig config, CaseStatus status, FailurePhase failurePhase, Throwable failure) {}
