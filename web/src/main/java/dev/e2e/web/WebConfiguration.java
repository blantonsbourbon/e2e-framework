package dev.e2e.web;

import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Browser.NewContextOptions;
import dev.e2e.core.*;
import java.nio.file.*;
import java.util.*;

/** Validated adapter options; all values originate from the immutable Core snapshot. */
final class WebConfiguration {
    final dev.e2e.core.Browser engine;
    final BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions();
    final NewContextOptions context = new NewContextOptions();
    final Path storageState;
    WebConfiguration(CaseScope scope) {
        var config = scope.config();
        engine = config.get(ConfigKeys.WEB_BROWSER);
        launch.setHeadless(!config.get(ConfigKeys.WEB_HEADED));
        context.setBaseURL(config.get(ConfigKeys.BASE_URL).toString());
        storageState = config.get(ConfigKeys.WEB_STORAGE_STATE);
        var options = config.get(ConfigKeys.WEB_OPTIONS);
        rejectUnknown(options, Set.of("launch", "context"), "web.options");
        var launchOptions = object(options.getOrDefault("launch", Map.of()), "web.options.launch");
        rejectUnknown(launchOptions, Set.of("executablePath", "channel", "args", "slowMo"), "web.options.launch");
        launchOptions.forEach((key, value) -> {
            switch (key) {
                case "executablePath" -> launch.setExecutablePath(path(value, key));
                case "channel" -> launch.setChannel(text(value, key));
                case "args" -> {
                    if (!(value instanceof List<?> list) || list.stream().anyMatch(v -> !(v instanceof String)))
                        throw invalid(key, "Expected string list");
                    launch.setArgs(list.stream().map(String.class::cast).toList());
                }
                case "slowMo" -> {
                    if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0)
                        throw invalid(key, "Expected nonnegative finite milliseconds");
                    launch.setSlowMo(number.doubleValue());
                }
                default -> throw invalid(key, "Unsupported option");
            }
        });
        var contextOptions = object(options.getOrDefault("context", Map.of()), "web.options.context");
        rejectUnknown(contextOptions, Set.of("acceptDownloads", "ignoreHTTPSErrors", "javaScriptEnabled", "bypassCSP",
            "locale", "timezoneId", "userAgent", "viewportSize"), "web.options.context");
        contextOptions.forEach((key, value) -> {
            switch (key) {
                case "acceptDownloads" -> context.setAcceptDownloads(bool(value, key));
                case "ignoreHTTPSErrors" -> context.setIgnoreHTTPSErrors(bool(value, key));
                case "javaScriptEnabled" -> context.setJavaScriptEnabled(bool(value, key));
                case "bypassCSP" -> context.setBypassCSP(bool(value, key));
                case "locale" -> context.setLocale(text(value, key));
                case "timezoneId" -> context.setTimezoneId(text(value, key));
                case "userAgent" -> context.setUserAgent(text(value, key));
                case "viewportSize" -> {
                    var size = object(value, key);
                    rejectUnknown(size, Set.of("width", "height"), key);
                    context.setViewportSize(positiveInteger(size.get("width"), key), positiveInteger(size.get("height"), key));
                }
                default -> throw invalid(key, "Unsupported option");
            }
        });
    }
    void preflight() {
        if (launch.channel != null && engine != dev.e2e.core.Browser.CHROMIUM)
            throw new ConfigException("web.options.launch.channel selects a Chromium distribution; use web.browser=chromium");
        if (launch.executablePath != null && (!Files.isRegularFile(launch.executablePath) || !Files.isExecutable(launch.executablePath)))
            throw new EnvironmentException("Browser executable unavailable. " + installInstructions());
        if (storageState != null && (!Files.isRegularFile(storageState) || !Files.isReadable(storageState)))
            throw new ConfigException("web.storage.state must be an existing readable file");
    }
    String installInstructions() {
        return "Install matching Playwright 1.61.0 browser and OS dependencies: java -cp <runtime-classpath> "
            + "com.microsoft.playwright.CLI install " + engine.name().toLowerCase(Locale.ROOT)
            + " (on supported Linux, use install --with-deps " + engine.name().toLowerCase(Locale.ROOT) + ").";
    }
    private static Map<String,Object> object(Object value, String key) {
        if (!(value instanceof Map<?,?> map)) throw invalid(key, "Expected options map");
        Map<String,Object> result = new LinkedHashMap<>();
        map.forEach((k,v) -> { if (!(k instanceof String name)) throw invalid(key, "Expected string keys"); result.put((String) k, v); });
        return result;
    }
    private static void rejectUnknown(Map<String,?> values, Set<String> allowed, String key) {
        for (var option : values.keySet()) if (!allowed.contains(option)) throw invalid(key + "." + option, "Unsupported option");
    }
    private static String text(Object value, String key) {
        if (!(value instanceof String text) || text.isBlank()) throw invalid(key, "Expected nonblank text");
        return text;
    }
    private static Path path(Object value, String key) {
        if (value instanceof Path path) return path;
        try { return Path.of(text(value, key)); }
        catch (InvalidPathException error) { throw new ConfigException("Invalid path for " + key, error); }
    }
    private static boolean bool(Object value, String key) {
        if (!(value instanceof Boolean result)) throw invalid(key, "Expected Boolean");
        return result;
    }
    private static int positiveInteger(Object value, String key) {
        if (!(value instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 1)
            throw invalid(key, "Expected positive integer");
        return n.intValue();
    }
    private static ConfigException invalid(String key, String detail) { return new ConfigException(detail + " for " + key); }
}
