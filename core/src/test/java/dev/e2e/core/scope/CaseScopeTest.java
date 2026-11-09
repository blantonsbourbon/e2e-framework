package dev.e2e.core.scope;

import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ResourceCleanupError;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.core.step.StepListener;
import dev.e2e.core.step.StepStatus;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CaseScopeTest {

    private static ConfigResolver emptyResolver() {
        return ConfigResolver.of(Map.of(), Map.of(), Map.of());
    }

    @Test
    void scopeExposesAFrozenValidatedConfigSnapshot() {
        CaseScope scope = CaseScope.open(emptyResolver(),
                CaseOverrides.fromMap(Map.of("run.target", "ci")));

        assertEquals("ci", scope.config().runTarget());
        assertSame(scope.config(), scope.config());
        assertNotNull(scope.caseBudget());
        assertNotNull(scope.actionBudget());
        assertNotNull(scope.assertionBudget());
        assertNotNull(scope.cleanupBudget());
        assertNotNull(scope.resources());
        assertFalse(scope.isClosed());
    }

    @Test
    void invalidConfigFailsBeforeAnyScopeOrDriverWork() {
        ConfigResolver bad = ConfigResolver.of(
                Map.of("E2E_TIMEOUTS_ACTION", "garbage"), Map.of(), Map.of());

        assertThrows(dev.e2e.core.error.ConfigError.class,
                () -> CaseScope.open(bad, CaseOverrides.empty()));
    }

    @Test
    void stepLifecycleIsReportedToListenersInOrder() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        List<String> events = new ArrayList<>();
        List<StepStatus> statuses = new ArrayList<>();

        scope.addStepListener(new StepListener() {
            @Override
            public void onStepStarted(Step step) {
                events.add("start:" + step.name());
            }

            @Override
            public void onStepFinished(Step step, StepStatus status,
                                       Throwable error) {
                events.add("finish:" + step.name());
                statuses.add(status);
            }

            @Override
            public void onEvidence(Evidence evidence) {
                events.add("evidence:" + evidence.name());
            }
        });

        StepHandle handle = scope.beginStep(Step.of("login"));
        handle.attach(Evidence.of("screenshot", "image/png", new byte[]{1, 2, 3}));
        handle.fail(new RuntimeException("boom"));
        handle.close();

        assertEquals(List.of("start:login", "evidence:screenshot", "finish:login"), events);
        assertEquals(List.of(StepStatus.FAILED), statuses);
    }

    @Test
    void passingStepReportsPassedStatus() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        List<StepStatus> statuses = new ArrayList<>();
        scope.addStepListener(new StepListener() {
            @Override
            public void onStepFinished(Step step, StepStatus status, Throwable error) {
                statuses.add(status);
            }
        });

        scope.beginStep(Step.of("navigate")).close();

        assertEquals(List.of(StepStatus.PASSED), statuses);
    }

    @Test
    void scopeLevelEvidenceReachesListeners() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        List<String> names = new ArrayList<>();
        scope.addStepListener(new StepListener() {
            @Override
            public void onEvidence(Evidence evidence) {
                names.add(evidence.name());
            }
        });

        scope.attachEvidence(Evidence.of("trace", "application/zip",
                "data".getBytes(StandardCharsets.UTF_8)));

        assertEquals(List.of("trace"), names);
    }

    @Test
    void evidenceContentIsReadableAndSensitiveFlagIsExposed() throws Exception {
        Evidence evidence = Evidence.of("creds", "text/plain",
                "secret".getBytes(StandardCharsets.UTF_8), true);

        assertTrue(evidence.sensitive());
        assertEquals("secret", new String(evidence.openContent().readAllBytes(),
                StandardCharsets.UTF_8));
        // openContent can be called repeatedly.
        assertEquals("secret", new String(evidence.openContent().readAllBytes(),
                StandardCharsets.UTF_8));
    }

    @Test
    void closeReleasesOnlyFrameworkOwnedResources() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        AtomicInteger ownedClosed = new AtomicInteger();
        AtomicInteger userClosed = new AtomicInteger();

        scope.resources().registerFrameworkOwned("browser", "b1", ownedClosed::incrementAndGet);
        scope.resources().registerUserProvided("app", "external",
                (AutoCloseable) userClosed::incrementAndGet);

        scope.close();
        scope.close(); // idempotent

        assertEquals(1, ownedClosed.get());
        assertEquals(0, userClosed.get());
        assertTrue(scope.isClosed());
    }

    @Test
    void cleanupFailureSurfacesAsResourceCleanupError() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        scope.resources().registerFrameworkOwned("browser", "b1",
                () -> { throw new Exception("cannot close"); });

        ResourceCleanupError error = assertThrows(ResourceCleanupError.class, scope::close);
        assertEquals(dev.e2e.core.error.ErrorKind.RESOURCE_CLEANUP, error.kind());
        assertTrue(scope.isClosed());
    }

    @Test
    void stepsCannotStartAfterClose() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        scope.close();

        assertThrows(IllegalStateException.class,
                () -> scope.beginStep(Step.of("late")));
    }

    @Test
    void stepParametersAreExposedToListeners() {
        CaseScope scope = CaseScope.open(emptyResolver(), CaseOverrides.empty());
        List<Map<String, Object>> seen = new ArrayList<>();
        scope.addStepListener(new StepListener() {
            @Override
            public void onStepStarted(Step step) {
                seen.add(step.parameters());
            }
        });

        scope.beginStep(Step.of("checkout", Map.of("sku", "A-1"))).close();

        assertEquals(Map.of("sku", "A-1"), seen.get(0));
    }

    @Test
    void evidenceContentStreamIsReadable() throws Exception {
        Evidence evidence = Evidence.of("log", "text/plain",
                "line1\nline2".getBytes(StandardCharsets.UTF_8));
        assertEquals("line1\nline2",
                new String(evidence.openContent().readAllBytes(), StandardCharsets.UTF_8));
        assertNotNull(new ByteArrayInputStream(new byte[0])); // sanity
    }
}
