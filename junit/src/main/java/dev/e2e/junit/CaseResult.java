package dev.e2e.junit;
import dev.e2e.core.CaseConfig;
import dev.e2e.core.Privacy;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
/** Final result. Config is null only when configuration resolution itself failed.
 * Privacy is resolved independently and remains available even for initialization failures. */
public record CaseResult(String caseId, String parameterKey, int attempt, UUID executionId,
                         CaseConfig config, CaseStatus status, FailurePhase failurePhase, Throwable failure,
                         Privacy privacy, Map<String,String> runtimeFacts) {
    public CaseResult { Objects.requireNonNull(privacy); runtimeFacts = Map.copyOf(runtimeFacts); }

    public CaseResult(String caseId, String parameterKey, int attempt, UUID executionId,
                      CaseConfig config, CaseStatus status, FailurePhase failurePhase, Throwable failure) {
        this(caseId, parameterKey, attempt, executionId, config, status, failurePhase, failure,
            config == null ? Privacy.process() : Privacy.from(config), Map.of());
    }
}
