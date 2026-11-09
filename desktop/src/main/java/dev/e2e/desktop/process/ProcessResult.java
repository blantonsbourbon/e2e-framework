package dev.e2e.desktop.process;

/**
 * Raw outcome of one CLI invocation: exit status plus the separately
 * captured, size-bounded stdout and stderr. {@code exitCode} is {@code -1}
 * when the process was still alive after the post-kill reap grace.
 */
public record ProcessResult(
        int exitCode,
        String stdout,
        String stderr,
        boolean timedOut,
        boolean interrupted,
        boolean stdoutOverflowed,
        boolean stderrOverflowed) {

    public boolean exited() {
        return exitCode >= 0;
    }
}
