package dev.e2e.core.scope;

import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.core.step.StepStatus;

/**
 * Handle for a step started via {@link CaseScope#beginStep(Step)}. Record the
 * outcome with {@link #succeed()}, {@link #fail(Throwable)} or
 * {@link #skip()}, attach diagnostics with {@link #attach(Evidence)}, then
 * {@link #close()} to emit the finished event. Closing is idempotent.
 */
public final class StepHandle implements AutoCloseable {

    private final CaseScope scope;
    private final Step step;
    private StepStatus status = StepStatus.PASSED;
    private Throwable error;
    private boolean finished;

    StepHandle(CaseScope scope, Step step) {
        this.scope = scope;
        this.step = step;
    }

    public Step step() {
        return step;
    }

    public void succeed() {
        this.status = StepStatus.PASSED;
        this.error = null;
    }

    public void fail(Throwable cause) {
        this.status = StepStatus.FAILED;
        this.error = cause;
    }

    public void skip() {
        this.status = StepStatus.SKIPPED;
        this.error = null;
    }

    public void attach(Evidence evidence) {
        scope.attachEvidence(evidence);
    }

    @Override
    public void close() {
        if (!finished) {
            finished = true;
            scope.notifyStepFinished(step, status, error);
        }
    }
}
