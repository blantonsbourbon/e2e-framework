package dev.e2e.core.config;

import dev.e2e.core.error.ConfigError;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Loads the "environment config file" precedence layer: an {@code e2e.properties}
 * file. An explicit file path may be given via the {@code e2e.config.file}
 * system property or the {@code E2E_CONFIG_FILE} environment variable; it takes
 * precedence over the {@code e2e.properties} classpath resource. A missing
 * explicitly-configured file is a {@link ConfigError}; a missing classpath
 * resource simply means no file layer.
 */
final class ConfigFiles {

    static final String CLASSPATH_RESOURCE = "e2e.properties";
    static final String PATH_PROPERTY = "e2e.config.file";
    static final String PATH_ENV = "E2E_CONFIG_FILE";

    private ConfigFiles() {
    }

    /** Loads the standard file layer from the real JVM environment. */
    static Map<String, String> loadStandard() {
        Properties merged = new Properties();

        // Classpath resource first (lower precedence within the file layer).
        try (InputStream in = ConfigFiles.class.getClassLoader()
                .getResourceAsStream(CLASSPATH_RESOURCE)) {
            if (in != null) {
                merged.load(in);
            }
        } catch (IOException e) {
            throw new ConfigError("Failed to read classpath " + CLASSPATH_RESOURCE,
                    e, null, Map.of("key", "config.file",
                            "value", CLASSPATH_RESOURCE));
        }

        String explicitPath = System.getProperty(PATH_PROPERTY);
        if (explicitPath == null || explicitPath.isBlank()) {
            explicitPath = System.getenv(PATH_ENV);
        }
        if (explicitPath != null && !explicitPath.isBlank()) {
            loadFileInto(Path.of(explicitPath), merged);
        }

        return toStringMap(merged);
    }

    /** Loads a single properties file; missing file is a {@link ConfigError}. */
    static Map<String, String> loadFile(Path path) {
        Properties props = new Properties();
        loadFileInto(path, props);
        return toStringMap(props);
    }

    private static void loadFileInto(Path path, Properties target) {
        if (!Files.isRegularFile(path)) {
            throw new ConfigError("Configured config file does not exist: " + path,
                    null, Map.of("key", "config.file", "value", path.toString()));
        }
        try (InputStream in = Files.newInputStream(path)) {
            target.load(in);
        } catch (IOException e) {
            throw new ConfigError("Failed to read config file: " + path,
                    e, null, Map.of("key", "config.file", "value", path.toString()));
        }
    }

    private static Map<String, String> toStringMap(Properties props) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String name : props.stringPropertyNames()) {
            map.put(name, props.getProperty(name));
        }
        return Collections.unmodifiableMap(map);
    }
}
