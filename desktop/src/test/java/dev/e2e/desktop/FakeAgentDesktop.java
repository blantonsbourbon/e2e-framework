package dev.e2e.desktop;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Contract-test double for the agent-desktop CLI. Pure Java: the tests launch
 * it through {@code ProcessBuilder} as
 * {@code java -cp <test-classpath> dev.e2e.desktop.FakeAgentDesktop <scenario> [args...]}.
 *
 * <p>The first argument selects the scenario; the remaining arguments are
 * echoed back inside {@code data.args} so tests can verify argument-list
 * passing. Every scenario that "succeeds" prints a single-line JSON envelope
 * on stdout shaped like the real CLI
 * ({@code {"version":"2.6","ok":true,"command":...,"data":{...}}}).
 */
public final class FakeAgentDesktop {

    private FakeAgentDesktop() {
    }

    public static void main(String[] args) throws Exception {
        // UI-mode double: a stateful app/window/tree/snapshot/ref protocol
        // served from AGENT_DESKTOP_HOME, selected via child env so the typed
        // API's plain command names reach it unchanged.
        if ("1".equals(System.getenv("FAKE_AGENT_DESKTOP_UI"))) {
            FakeAgentDesktopUi.run(args);
            return;
        }
        String scenario = args.length == 0 ? "ok" : args[0];
        switch (scenario) {
            case "ok", "snapshot", "click", "status", "wait", "find", "session" -> ok(scenario, args);
            case "version" -> version();
            case "version-bad" -> versionBad();
            case "env" -> env(args);
            case "fail" -> fail();
            case "fail-zero" -> failZero();
            case "fail-noerror" -> failNoError();
            case "nonzero-garbage" -> nonzeroGarbage();
            case "empty" -> { /* exit 0, no stdout */ }
            case "malformed" -> raw("}{ this is not json\n");
            case "badver" -> badVersion();
            case "missing-ok" -> raw("{\"version\":\"2.6\",\"command\":\"x\",\"data\":{}}\n");
            case "missing-data" -> raw("{\"version\":\"2.6\",\"ok\":true,\"command\":\"x\"}\n");
            case "ok-nonzero" -> okNonZero();
            case "extra-fields" -> extraFields();
            case "stderr-flood" -> stderrFlood();
            case "stdout-flood" -> stdoutFlood();
            case "hang" -> hang();
            default -> ok(scenario, args);
        }
    }

    private static String commandOf(String scenario, String[] args) {
        // The real envelope echoes the CLI command name; for the fake the
        // scenario doubles as the command unless extra args were supplied.
        return scenario;
    }

    private static void ok(String scenario, String[] args) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"version\":\"2.6\",\"ok\":true,\"command\":\"")
                .append(escape(commandOf(scenario, args)))
                .append("\",\"data\":{\"args\":[");
        for (int i = 1; i < args.length; i++) {
            if (i > 1) {
                sb.append(',');
            }
            sb.append('\"').append(escape(args[i])).append('\"');
        }
        sb.append("],\"synthetic\":true}}");
        println(sb.toString());
    }

    private static void version() {
        println("{\"version\":\"2.6\",\"ok\":true,\"command\":\"version\","
                + "\"data\":{\"version\":\"1.0.1\",\"os\":\"linux\",\"target\":\"x86_64\"}}");
    }

    private static void versionBad() {
        println("{\"version\":\"2.6\",\"ok\":true,\"command\":\"version\","
                + "\"data\":{\"version\":\"0.0.0-test\",\"os\":\"linux\",\"target\":\"x86_64\"}}");
    }

    private static void env(String[] args) {
        String home = System.getenv("AGENT_DESKTOP_HOME");
        println("{\"version\":\"2.6\",\"ok\":true,\"command\":\"env\",\"data\":{"
                + "\"state_root\":" + (home == null ? "null" : "\"" + escape(home) + "\"")
                + ",\"cwd\":\"" + escape(System.getProperty("user.dir")) + "\""
                + ",\"args\":[" + joinArgs(args) + "]}}");
    }

    private static void fail() {
        println("{\"version\":\"2.6\",\"ok\":false,\"command\":\"fail\","
                + "\"error\":{\"code\":\"FAKE_ERROR\",\"message\":\"synthetic failure\","
                + "\"suggestion\":\"retry later\",\"disposition\":{\"delivery\":\"not_delivered\",\"retry\":\"safe\"}}}");
        System.exit(1);
    }

    private static void failZero() {
        // ok:false envelope but exit code 0 — an inconsistent state.
        println("{\"version\":\"2.6\",\"ok\":false,\"command\":\"fail-zero\","
                + "\"error\":{\"code\":\"FAKE_ZERO\",\"message\":\"lied about exit code\"}}");
    }

    private static void failNoError() {
        // ok:false without the required error object.
        println("{\"version\":\"2.6\",\"ok\":false,\"command\":\"fail-noerror\"}");
        System.exit(1);
    }

    private static void nonzeroGarbage() {
        raw("this is not an envelope at all\n");
        System.exit(3);
    }

    private static void badVersion() {
        println("{\"version\":\"99.0\",\"ok\":true,\"command\":\"badver\",\"data\":{}}");
    }

    private static void okNonZero() {
        // ok:true envelope but non-zero exit — contradictory state.
        println("{\"version\":\"2.6\",\"ok\":true,\"command\":\"ok-nonzero\",\"data\":{}}");
        System.exit(7);
    }

    private static void extraFields() {
        println("{\"version\":\"2.6\",\"ok\":true,\"command\":\"extra-fields\","
                + "\"data\":{\"known\":1},\"future_field\":{\"nested\":[1,2,{\"x\":true}]},"
                + "\"another\":\"ignored\"}");
    }

    private static void stderrFlood() throws IOException {
        OutputStream err = System.err;
        byte[] chunk = new byte[8192];
        java.util.Arrays.fill(chunk, (byte) 'e');
        for (int i = 0; i < 512; i++) { // ~4 MiB, far above any test cap
            err.write(chunk);
        }
        err.flush();
        ok("stderr-flood", new String[0]);
    }

    private static void stdoutFlood() throws IOException {
        OutputStream out = System.out;
        byte[] chunk = new byte[8192];
        java.util.Arrays.fill(chunk, (byte) 'x');
        for (int i = 0; i < 512; i++) { // ~4 MiB of non-JSON noise
            out.write(chunk);
        }
        out.flush();
    }

    private static void hang() throws InterruptedException {
        Thread.sleep(120_000);
    }

    private static String joinArgs(String[] args) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.length; i++) {
            if (i > 1) {
                sb.append(',');
            }
            sb.append('\"').append(escape(args[i])).append('\"');
        }
        return sb.toString();
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static void println(String s) {
        System.out.println(s);
        System.out.flush();
    }

    private static void raw(String s) {
        System.out.print(s);
        System.out.flush();
    }
}
