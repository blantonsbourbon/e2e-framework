package dev.e2e.junit.fixtures;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Passing cases exercising injection, config freeze, steps, sessions. */
@ExtendWith(E2eExtension.class)
public class PassingCases {

    @Test
    void plainPass(CaseContext context) {
        Recorder.EVENTS.add("body:plainPass");
        assertNotNull(context);
        assertEquals("plainPass", context.caseId());
        assertEquals(null, context.paramKey());
        E2eConfig config = context.config();
        assertNotNull(config);
        assertEquals("local", config.runTarget());
        assertTrue(context.caseBudget().remaining().compareTo(Duration.ZERO) > 0);
    }

    @Test
    void scopeInjection(CaseContext ignored, dev.e2e.core.scope.CaseScope scope) {
        assertNotNull(scope);
        assertSame(scope.config(), ignored.config());
    }

    @E2eCase(id = "checkout.flow",
            config = {"base.url=https://example.test", "browser.name=firefox"})
    @Test
    void configuredPass(CaseContext context) {
        Recorder.EVENTS.add("body:configuredPass");
        assertEquals("checkout.flow", context.caseId());
        assertEquals("https://example.test", context.config().baseUrl());
        assertEquals(dev.e2e.core.config.BrowserName.FIREFOX,
                context.config().browser());
    }

    @Test
    void stepsAndEvidence(CaseContext context) {
        try (StepHandle step = context.beginStep(Step.of("demo-step"))) {
            step.succeed();
        }
        context.attachEvidence(Evidence.of("note.txt", "text/plain",
                "hello".getBytes()));
    }

    @Test
    void lazyWebSession(CaseContext context) throws Exception {
        final boolean[] created = {false};
        context.installWebSessionFactory(scope -> {
            created[0] = true;
            return Recorder.recordingCloseable("web");
        });
        AutoCloseable first = context.webSession();
        AutoCloseable second = context.webSession();
        assertSame(first, second);
        assertTrue(created[0]);
        assertEquals(1, context.resources().snapshot().stream()
                .filter(r -> r.frameworkOwned() && "web-session".equals(r.kind()))
                .count());
    }

    @Test
    void desktopSessionWithoutFactoryFails(CaseContext context) {
        try {
            context.desktopSession();
        } catch (IllegalStateException expected) {
            return;
        } catch (Exception e) {
            throw new AssertionError("unexpected", e);
        }
        throw new AssertionError("expected IllegalStateException");
    }

    @Test
    void resourceClosedOnSuccess(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "res-1",
                Recorder.recordingCloseable("res-1"));
        Recorder.EVENTS.add("body:resourceClosedOnSuccess");
    }
}
