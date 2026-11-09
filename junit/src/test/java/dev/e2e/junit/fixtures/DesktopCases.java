package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseRequirement;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Desktop selection cases: unsupported OS must fail, not skip green. */
@ExtendWith(E2eExtension.class)
public class DesktopCases {

    @E2eCase(requires = CaseRequirement.DESKTOP)
    @Test
    void desktopRequiredByAnnotation(CaseContext context) {
        Recorder.BODY_RAN = true;
    }

    @Tag("desktop")
    @Test
    void desktopRequiredByTag(CaseContext context) {
        Recorder.BODY_RAN = true;
    }

    @Test
    void webOnlyDoesNotCheckDesktop(CaseContext context) {
        Recorder.EVENTS.add("body:webOnlyDoesNotCheckDesktop");
    }
}
