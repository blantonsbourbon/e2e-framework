package dev.e2e.core;
/** Reporting callbacks run on the case's owning thread. */
public interface StepListener {
    void started(StepDescription step);
    void finished(StepDescription step, Throwable failure);
}
