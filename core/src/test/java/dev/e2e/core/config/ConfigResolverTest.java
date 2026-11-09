package dev.e2e.core.config;

import dev.e2e.core.error.ConfigError;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigResolverTest {

    private static ConfigResolver resolver(Map<String, String> env,
                                           Map<String, String> file,
                                           Map<String, String> sysProps) {
        return ConfigResolver.of(env, file, sysProps);
    }

    @Test
    void frameworkDefaultsApplyWhenNothingIsConfigured() {
        E2eConfig config = resolver(Map.of(), Map.of(), Map.of()).resolve();

        assertEquals(E2eConfig.defaults(), config);
        assertEquals("local", config.runTarget());
        assertNull(config.baseUrl());
        assertEquals(BrowserName.CHROMIUM, config.browser());
        assertEquals(RunMode.HEADLESS, config.mode());
        assertEquals(Duration.ofSeconds(30), config.actionTimeout());
        assertEquals(Duration.ofSeconds(30), config.assertionTimeout());
        assertEquals(Duration.ofMinutes(5), config.caseTimeout());
        assertEquals(Duration.ofSeconds(30), config.cleanupTimeout());
        assertEquals(1, config.maxConcurrency());
        assertEquals(0, config.maxReruns());
        assertEquals(AttachmentPolicy.ON_FAILURE, config.attachmentPolicy());
        assertFalse(config.allowEmptySelection());
        assertTrue(config.sensitiveScreenshots());
        assertFalse(config.attachToExisting());
        assertFalse(config.desktopForegroundInput());
        assertEquals(List.of(), config.appArgs());
    }

    @Test
    void precedenceRunsFromDefaultsUpToCaseOverride() {
        // Only config file set.
        E2eConfig fromFile = resolver(Map.of(), Map.of("run.target", "file-env"), Map.of())
                .resolve();
        assertEquals("file-env", fromFile.runTarget());

        // Environment variable beats config file.
        E2eConfig fromEnv = resolver(
                Map.of("E2E_RUN_TARGET", "env-target"),
                Map.of("run.target", "file-env"),
                Map.of()).resolve();
        assertEquals("env-target", fromEnv.runTarget());

        // JVM system property beats environment variable.
        E2eConfig fromSys = resolver(
                Map.of("E2E_RUN_TARGET", "env-target"),
                Map.of("run.target", "file-env"),
                Map.of("run.target", "sys-target")).resolve();
        assertEquals("sys-target", fromSys.runTarget());

        // The "e2e."-prefixed system property is the most specific system level.
        E2eConfig fromPrefixedSys = resolver(
                Map.of("E2E_RUN_TARGET", "env-target"),
                Map.of(),
                Map.of("run.target", "sys-target", "e2e.run.target", "prefixed-target"))
                .resolve();
        assertEquals("prefixed-target", fromPrefixedSys.runTarget());

        // Per-case explicit override beats everything.
        E2eConfig fromCase = resolver(
                Map.of("E2E_RUN_TARGET", "env-target"),
                Map.of("run.target", "file-env"),
                Map.of("run.target", "sys-target"))
                .resolve(CaseOverrides.fromMap(Map.of("run.target", "case-target")));
        assertEquals("case-target", fromCase.runTarget());
    }

    @Test
    void environmentVariablesUseCanonicalE2eNames() {
        E2eConfig config = resolver(Map.ofEntries(
                Map.entry("E2E_RUN_TARGET", "staging"),
                Map.entry("E2E_BASE_URL", "https://staging.example.com"),
                Map.entry("E2E_BROWSER_NAME", "webkit"),
                Map.entry("E2E_MODE", "headed"),
                Map.entry("E2E_APP_ATTACH_EXISTING", "true"),
                Map.entry("E2E_WINDOW_TITLE", "Main Window"),
                Map.entry("E2E_TIMEOUTS_ACTION", "PT45S"),
                Map.entry("E2E_EXECUTION_MAX_RERUNS", "2"),
                Map.entry("E2E_ATTACHMENTS_POLICY", "always"),
                Map.entry("E2E_EXECUTION_ALLOW_EMPTY", "true"),
                Map.entry("E2E_ATTACHMENTS_SENSITIVE_SCREENSHOTS", "false")),
                Map.of(), Map.of()).resolve();

        assertEquals("staging", config.runTarget());
        assertEquals("https://staging.example.com", config.baseUrl());
        assertEquals(BrowserName.WEBKIT, config.browser());
        assertEquals(RunMode.HEADED, config.mode());
        assertTrue(config.attachToExisting());
        assertEquals("Main Window", config.windowTitle());
        assertEquals(Duration.ofSeconds(45), config.actionTimeout());
        assertEquals(2, config.maxReruns());
        assertEquals(AttachmentPolicy.ALWAYS, config.attachmentPolicy());
        assertTrue(config.allowEmptySelection());
        assertFalse(config.sensitiveScreenshots());
    }

    @Test
    void typedValuesAreParsedFromEveryLayer() {
        E2eConfig config = resolver(
                Map.of("E2E_APP_ARGS", "--flag, value with spaces ,,--other=1"),
                Map.of("timeouts.cleanup", "2500ms"),
                Map.of("execution.concurrency", "4")).resolve();

        assertEquals(List.of("--flag", "value with spaces", "--other=1"), config.appArgs());
        assertEquals(Duration.ofMillis(2500), config.cleanupTimeout());
        assertEquals(4, config.maxConcurrency());
    }

    @Test
    void invalidTypeFailsWithStructuredConfigError() {
        ConfigError error = assertThrows(ConfigError.class, () ->
                resolver(Map.of("E2E_TIMEOUTS_ACTION", "not-a-duration"), Map.of(), Map.of())
                        .resolve());

        assertEquals(dev.e2e.core.error.ErrorKind.CONFIG, error.kind());
        assertEquals("timeouts.action", error.context().get("key"));
        assertEquals("env-var", error.context().get("source"));
        assertEquals("not-a-duration", error.context().get("value"));
        assertNotNull(error.getCause());
    }

    @Test
    void invalidEnumAndUrlAreRejectedBeforeUse() {
        assertThrows(ConfigError.class, () ->
                resolver(Map.of("E2E_BROWSER_NAME", "netscape"), Map.of(), Map.of()).resolve());

        ConfigError urlError = assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of("base.url", "not a url")).resolve());
        assertEquals("base.url", urlError.context().get("key"));
        assertEquals("system-property", urlError.context().get("source"));
    }

    @Test
    void unknownCaseOverrideKeyIsRejected() {
        ConfigError error = assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of())
                        .resolve(CaseOverrides.fromMap(Map.of("bogus.key", "x"))));

        assertEquals("bogus.key", error.context().get("key"));
        assertEquals("case-override", error.context().get("source"));
    }

    @Test
    void headlessModeConflictsWithDesktopForegroundInput() {
        ConfigError error = assertThrows(ConfigError.class, () ->
                resolver(Map.of(
                        "E2E_MODE", "headless",
                        "E2E_DESKTOP_FOREGROUND_INPUT", "true"), Map.of(), Map.of()).resolve());

        assertEquals(dev.e2e.core.error.ErrorKind.CONFIG, error.kind());
        assertTrue(error.getMessage().contains("foreground"));
    }

    @Test
    void attachToExistingRequiresWindowCriteria() {
        ConfigError error = assertThrows(ConfigError.class, () ->
                resolver(Map.of("E2E_APP_ATTACH_EXISTING", "true"), Map.of(), Map.of()).resolve());
        assertEquals(dev.e2e.core.error.ErrorKind.CONFIG, error.kind());

        // With window criteria present the same settings resolve cleanly.
        E2eConfig ok = resolver(Map.of(
                "E2E_APP_ATTACH_EXISTING", "true",
                "E2E_WINDOW_APP_NAME", "MyApp.exe"), Map.of(), Map.of()).resolve();
        assertTrue(ok.attachToExisting());
    }

    @Test
    void outOfRangeNumericValuesFailValidation() {
        assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of("execution.concurrency", "0")).resolve());
        assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of("execution.max-reruns", "-1")).resolve());
        assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of("timeouts.action", "PT0S")).resolve());
        assertThrows(ConfigError.class, () ->
                resolver(Map.of(), Map.of(), Map.of("timeouts.cleanup", "-5s")).resolve());
    }

    @Test
    void resolvedSnapshotIsFrozenAndIndependentOfLaterChanges() {
        Map<String, String> sysProps = new java.util.HashMap<>();
        sysProps.put("run.target", "before");
        ConfigResolver resolver = resolver(Map.of(), Map.of(), sysProps);

        E2eConfig first = resolver.resolve();
        assertEquals("before", first.runTarget());

        // The resolver snapshots its sources at construction; mutating the
        // original map must not retroactively change already-resolved configs.
        sysProps.put("run.target", "after");
        E2eConfig second = resolver.resolve();

        assertEquals("before", first.runTarget());
        assertEquals("before", second.runTarget());
        assertNotSame(first, second);

        // A resolver built after the change sees the new value — proving each
        // resolve() produces a fresh immutable snapshot of its sources.
        E2eConfig third = resolver(Map.of(), Map.of(), sysProps).resolve();
        assertEquals("after", third.runTarget());
    }

    @Test
    void appArgsListIsUnmodifiable() {
        E2eConfig config = resolver(
                Map.of("E2E_APP_ARGS", "a,b"), Map.of(), Map.of()).resolve();
        assertThrows(UnsupportedOperationException.class,
                () -> config.appArgs().add("c"));
    }

    @Test
    void caseOverridesBuilderProducesTypedValues() {
        E2eConfig config = resolver(Map.of(), Map.of(), Map.of()).resolve(
                CaseOverrides.builder()
                        .runTarget("case-run")
                        .browser(BrowserName.FIREFOX)
                        .mode(RunMode.HEADED)
                        .baseUrl("https://case.example.com")
                        .appPath("/opt/app")
                        .appArgs(List.of("--x", "1"))
                        .windowTitle("Case Window")
                        .playwrightDriverPath("/drivers/pw")
                        .agentDesktopPath("agent-desktop.exe")
                        .agentDesktopStateDir("/state")
                        .desktopForegroundInput(true)
                        .actionTimeout(Duration.ofSeconds(7))
                        .assertionTimeout(Duration.ofSeconds(8))
                        .caseTimeout(Duration.ofMinutes(9))
                        .cleanupTimeout(Duration.ofSeconds(10))
                        .maxConcurrency(3)
                        .maxReruns(1)
                        .resultsDirectory("/results")
                        .allureResultsDirectory("/allure")
                        .attachmentPolicy(AttachmentPolicy.DISABLED)
                        .allowEmptySelection(true)
                        .sensitiveScreenshots(false)
                        .build());

        assertEquals("case-run", config.runTarget());
        assertEquals(BrowserName.FIREFOX, config.browser());
        assertEquals(RunMode.HEADED, config.mode());
        assertEquals("https://case.example.com", config.baseUrl());
        assertEquals("/opt/app", config.appPath());
        assertEquals(List.of("--x", "1"), config.appArgs());
        assertEquals("Case Window", config.windowTitle());
        assertEquals("/drivers/pw", config.playwrightDriverPath());
        assertEquals("agent-desktop.exe", config.agentDesktopPath());
        assertEquals("/state", config.agentDesktopStateDir());
        assertTrue(config.desktopForegroundInput());
        assertEquals(Duration.ofSeconds(7), config.actionTimeout());
        assertEquals(Duration.ofSeconds(8), config.assertionTimeout());
        assertEquals(Duration.ofMinutes(9), config.caseTimeout());
        assertEquals(Duration.ofSeconds(10), config.cleanupTimeout());
        assertEquals(3, config.maxConcurrency());
        assertEquals(1, config.maxReruns());
        assertEquals("/results", config.resultsDirectory());
        assertEquals("/allure", config.allureResultsDirectory());
        assertEquals(AttachmentPolicy.DISABLED, config.attachmentPolicy());
        assertTrue(config.allowEmptySelection());
        assertFalse(config.sensitiveScreenshots());
    }
}

class ConfigKeysCoverageTest {

    /**
     * ConfigKeys.ALL is the single known-key list; every public String
     * constant must be registered or case overrides would be rejected (or
     * worse, accepted keys would be missing from the catalog).
     */
    @Test
    void allKeyConstantsAreRegisteredInAll() throws Exception {
        for (var field : ConfigKeys.class.getDeclaredFields()) {
            if (field.getType() == String.class
                    && java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                String key = (String) field.get(null);
                assertTrue(ConfigKeys.ALL.contains(key),
                        "ConfigKeys." + field.getName() + " ('" + key
                                + "') missing from ConfigKeys.ALL");
            }
        }
    }

    @Test
    void newDesktopDriverKeysResolveThroughOverrides() {
        E2eConfig config = ConfigResolver.of(Map.of(), Map.of(), Map.of())
                .resolve(CaseOverrides.builder()
                        .agentDesktopVersion("1.2.3")
                        .agentDesktopProtocolVersions(List.of("2.6", "2.7"))
                        .build());
        assertEquals("1.2.3", config.agentDesktopVersion());
        assertEquals(List.of("2.6", "2.7"), config.agentDesktopProtocolVersions());
    }

    @Test
    void emptyProtocolVersionsAreRejected() {
        ConfigError error = assertThrows(ConfigError.class,
                () -> ConfigResolver.of(Map.of(), Map.of(),
                        Map.of("drivers.agent-desktop.protocol-versions", ""))
                        .resolve());
        assertTrue(String.valueOf(error.context()).contains(
                "drivers.agent-desktop.protocol-versions"));
    }
}
