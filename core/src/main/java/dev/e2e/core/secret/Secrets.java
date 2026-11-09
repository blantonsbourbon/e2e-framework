package dev.e2e.core.secret;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Registry of secret values used to mask sensitive data <em>before</em>
 * serialization into reports, logs and attachments (spec: 密钥采用环境注入，
 * 敏感参数在序列化前排除或脱敏；报告显示层的隐藏不能代替原始数据处理).
 *
 * <h2>Sources</h2>
 * <ul>
 *   <li><b>Environment-injected credentials</b>: lazily collected once from
 *       {@link System#getenv()} — every variable whose name looks credential-
 *       bearing ({@link #isSensitiveName(String)}: password, secret, token,
 *       api key, credential, private key, …) contributes its value.</li>
 *   <li><b>Explicit registration</b>: callers that obtain a secret through
 *       another channel (a login fixture, a vault client, a config file)
 *       call {@link #register(CharSequence)} so it is masked everywhere the
 *       framework serializes text.</li>
 * </ul>
 *
 * <p>{@link #mask(String)} replaces every known secret occurrence with
 * {@code ***}. Only values of at least {@value #MIN_SECRET_LENGTH} characters
 * are masked — shorter values would produce false positives. Reporting code
 * (Allure step parameters, status details, diagnostic attachments, text
 * evidence) must route all user-influenced strings through {@link #mask}
 * before writing them; binary attachments that cannot be reliably masked
 * must instead be marked {@link dev.e2e.core.step.Evidence#sensitive()} or
 * suppressed by attachment policy.
 *
 * <p>Thread-safe; intended for the whole JVM/run. {@link #clear()} exists
 * for test isolation.
 */
public final class Secrets {

    /** Secrets shorter than this are ignored to avoid masking noise. */
    static final int MIN_SECRET_LENGTH = 4;

    private static final String MASK = "***";

    /**
     * Name fragments that mark an environment variable or parameter as
     * credential-bearing. Matching is case-insensitive and ignores
     * {@code _}, {@code -} and {@code .} separators.
     */
    private static final Pattern SENSITIVE_NAME = Pattern.compile(
            ".*(password|passwd|pwd|secret|token|credential|apikey"
                    + "|accesskey|privatekey|oauth|authorization).*");

    private static final Set<String> REGISTERED = ConcurrentHashMap.newKeySet();
    private static volatile List<String> envSecrets;

    private Secrets() {
    }

    /**
     * Registers an explicit secret value so {@link #mask(String)} redacts it.
     * Blank values and values shorter than {@value #MIN_SECRET_LENGTH}
     * characters are ignored.
     */
    public static void register(CharSequence secret) {
        if (secret == null) {
            return;
        }
        String value = secret.toString();
        if (value.length() >= MIN_SECRET_LENGTH) {
            REGISTERED.add(value);
        }
    }

    /** Removes all explicitly registered secrets and drops the env cache. */
    public static void clear() {
        REGISTERED.clear();
        envSecrets = null;
    }

    /**
     * Whether a variable/parameter name marks its value as credential-bearing
     * (e.g. {@code DB_PASSWORD}, {@code apiToken}, {@code client-secret}).
     */
    public static boolean isSensitiveName(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        // Separator-insensitive: api-key, api_key, APIKEY all compact to
        // "apikey".
        String compact = name.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[_\\-.\\s]", "");
        return SENSITIVE_NAME.matcher(compact).matches();
    }

    /**
     * Returns {@code text} with every known secret occurrence replaced by
     * {@code ***}. Returns the input unchanged when it is null, blank, or no
     * secrets are known.
     */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        List<String> secrets = allSecrets();
        if (secrets.isEmpty()) {
            return text;
        }
        String masked = text;
        for (String secret : secrets) {
            if (masked.contains(secret)) {
                masked = masked.replace(secret, MASK);
            }
        }
        return masked;
    }

    /** Number of currently known secret values (explicit + environment). */
    public static int knownCount() {
        return allSecrets().size();
    }

    private static List<String> allSecrets() {
        List<String> env = environmentSecrets();
        if (REGISTERED.isEmpty()) {
            return env;
        }
        List<String> all = new ArrayList<>(env.size() + REGISTERED.size());
        all.addAll(env);
        all.addAll(REGISTERED);
        return all;
    }

    private static List<String> environmentSecrets() {
        List<String> cached = envSecrets;
        if (cached == null) {
            synchronized (Secrets.class) {
                cached = envSecrets;
                if (cached == null) {
                    cached = detectEnvSecrets(System.getenv());
                    envSecrets = cached;
                }
            }
        }
        return cached;
    }

    /**
     * Extracts secret values from an environment map: every entry whose name
     * is credential-bearing contributes its value. Package-visible for tests.
     */
    static List<String> detectEnvSecrets(Map<String, String> env) {
        if (env == null || env.isEmpty()) {
            return List.of();
        }
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, String> e : env.entrySet()) {
            String value = e.getValue();
            if (isSensitiveName(e.getKey()) && value != null
                    && value.length() >= MIN_SECRET_LENGTH) {
                found.add(value);
            }
        }
        return Collections.unmodifiableList(found);
    }
}
