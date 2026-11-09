package dev.e2e.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CaseConfigTest {
    @Test void resolvesAllFiveLevelsAndFreezesEachCase() {
        Properties system = new Properties();
        system.setProperty("e2e.web.browser", "firefox");
        Map<String,Object> file = new HashMap<>(Map.of("web.browser", "webkit"));
        Map<String,String> env = Map.of("E2E_WEB_BROWSER", "chromium");
        assertEquals(Browser.CHROMIUM, CaseConfig.resolve(Map.of(), new Properties(), Map.of(), Map.of()).get(ConfigKeys.WEB_BROWSER));
        assertEquals(Browser.WEBKIT, CaseConfig.resolve(Map.of(), new Properties(), Map.of(), file).get(ConfigKeys.WEB_BROWSER));
        assertEquals(Browser.CHROMIUM, CaseConfig.resolve(Map.of(), new Properties(), env, file).get(ConfigKeys.WEB_BROWSER));
        assertEquals(Browser.FIREFOX, CaseConfig.resolve(Map.of(), system, env, file).get(ConfigKeys.WEB_BROWSER));
        Map<String,Object> overrides = new HashMap<>(Map.of("web.browser", "webkit"));
        CaseConfig frozen = CaseConfig.resolve(overrides, system, env, file);
        overrides.put("web.browser", "firefox");
        file.clear(); system.clear();
        assertEquals(Browser.WEBKIT, frozen.get(ConfigKeys.WEB_BROWSER));
    }
    @Test void validatesWinningValuesAndConflictingApplicationOwnershipBeforeReturningSnapshot() {
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("web.headed", "perhaps"), new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("timeout.action", "-1"), new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("desktop.application", "app.exe", "desktop.attach.pid", "12"), new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("retry.count", "-1"), new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("web.broswer", "firefox"), new Properties(), Map.of(), Map.of()));
        assertEquals(Browser.FIREFOX, CaseConfig.resolve(Map.of("web.browser", "firefox"), new Properties(), Map.of(), Map.of("web.browser", "invalid")).get(ConfigKeys.WEB_BROWSER));
    }
    @Test void freezesAdapterOptionsAndSupportsFullExecutionConfiguration() throws Exception {
        List<Object> flags = new ArrayList<>(List.of("--safe"));
        Map<String,Object> driverOptions = new HashMap<>(Map.of("flags", flags, "scale", 2));
        Map<String,Object> values = new HashMap<>();
        values.put("run.target", "cross_platform");
        values.put("web.options", driverOptions);
        values.put("desktop.arguments", List.of("one argument with spaces", "--flag"));
        values.put("desktop.foreground.input", true);
        values.put("desktop.session", "interactive-7");
        values.put("timeout.case", "PT2M");
        values.put("timeout.cleanup", "5000");
        values.put("results.directory", "build/shard-1");
        values.put("evidence.policy", "none");
        values.put("retry.count", 2);
        CaseConfig snapshot = CaseConfig.resolve(values, new Properties(), Map.of(), Map.of());
        flags.add("--mutated"); driverOptions.clear();
        assertEquals(List.of("--safe"), snapshot.get(ConfigKeys.WEB_OPTIONS).get("flags"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.get(ConfigKeys.WEB_OPTIONS).put("new", 1));
        assertEquals(RunTarget.CROSS_PLATFORM, snapshot.get(ConfigKeys.RUN_TARGET));
        assertEquals(List.of("one argument with spaces", "--flag"), snapshot.get(ConfigKeys.DESKTOP_ARGUMENTS));
        assertEquals(java.time.Duration.ofMinutes(2), snapshot.get(ConfigKeys.CASE_TIMEOUT));
        assertEquals(java.time.Duration.ofSeconds(5), snapshot.get(ConfigKeys.CLEANUP_TIMEOUT));
        assertEquals(java.nio.file.Path.of("build/shard-1"), snapshot.get(ConfigKeys.RESULTS_DIRECTORY));
        assertEquals(EvidencePolicy.NONE, snapshot.get(ConfigKeys.EVIDENCE_POLICY));
        assertEquals("interactive-7", snapshot.get(ConfigKeys.DESKTOP_SESSION));
        assertEquals(2, snapshot.get(ConfigKeys.RETRY_COUNT));
    }

    @Test void loadsEnvironmentPropertiesWithoutMutatingTheFile() throws Exception {
        java.nio.file.Path file = java.nio.file.Files.createTempFile("e2e-config", ".properties");
        try {
            java.nio.file.Files.writeString(file, "web.browser=webkit\ntimeout.action=250\n");
            CaseConfig config = CaseConfig.resolve(Map.of(), new Properties(), Map.of(), CaseConfig.load(file));
            assertEquals(Browser.WEBKIT, config.get(ConfigKeys.WEB_BROWSER));
            assertEquals(java.time.Duration.ofMillis(250), config.get(ConfigKeys.ACTION_TIMEOUT));
        } finally { java.nio.file.Files.delete(file); }
    }
    @Test void rejectsExplicitNullForRequiredValuesAndMutableNativeOptions() {
        Map<String,Object> nulls = new HashMap<>();
        nulls.put("timeout.action", null);
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(nulls, new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("web.options", Map.of("mutable", new StringBuilder())), new Properties(), Map.of(), Map.of()));
    }
    @Test void pathAndTextSettingsRejectWrongJavaTypes() {
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("desktop.application", 42), new Properties(), Map.of(), Map.of()));
        assertThrows(ConfigException.class, () -> CaseConfig.resolve(Map.of("desktop.window.title", List.of("bad")), new Properties(), Map.of(), Map.of()));
    }
}
