package dev.e2e.desktop;

import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Arrays;

/** A real Java subprocess exercising the native CLI boundary. */
public final class FakeDesktopCli {
    private static final String VERSION = "{\"version\":\"2.6\",\"ok\":true,\"command\":\"version\",\"data\":{\"version\":\"1.2.0\",\"target\":\"x86_64\",\"os\":\"linux\"},\"future\":42}";
    private static final String SUCCESS = "{\"version\":\"2.6\",\"ok\":true,\"command\":\"snapshot\",\"data\":{\"complete\":true,\"tree\":{\"role\":\"window\"}}}";
    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        String command = args[1];
        if (command.equals("version")) {
            System.out.print(scenario.equals("binary-version") ? VERSION.replace("1.2.0", "1.1.0") : VERSION);
            return;
        }
        switch (scenario) {
            case "echo" -> {
                System.out.print("{\"version\":\"2.6\",\"ok\":true,\"command\":\"snapshot\",\"data\":{\"arguments\":\""
                        + encoded(String.join("\0", Arrays.copyOfRange(args, 2, args.length))) + "\",\"cwd\":\""
                        + encoded(System.getProperty("user.dir")) + "\",\"state\":\""
                        + encoded(System.getenv("AGENT_DESKTOP_HOME")) + "\"}}");
            }
            case "sleep", "child" -> Thread.sleep(30_000);
            case "spawn" -> {
                Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("java.class.path"), FakeDesktopCli.class.getName(), "child", "snapshot")
                        .inheritIO().start();
                System.err.println("CHILD_PID=" + child.pid());
                System.err.flush();
                child.waitFor();
                Thread.sleep(30_000);
            }
            case "stderr-flood" -> { System.err.print("x".repeat(2_000_000)); System.out.print(SUCCESS); }
            case "stdout-flood" -> { System.out.print("x".repeat(2_000_000)); System.err.print("diagnostic"); }
            case "native-error", "native-error-zero-exit", "missing-disposition" -> {
                System.out.print("{\"version\":\"2.6\",\"ok\":false,\"command\":\"snapshot\",\"error\":{\"code\":\"STALE_REF\",\"message\":\"ref absent\",\"disposition\":{\"delivery\":\"not_delivered\",\"retry\":\"safe\"},\"recovery\":{\"strategy\":\"refresh_snapshot_then_retry_original\",\"retryable\":true}}}"
                        .replace(scenario.equals("missing-disposition") ? "\"disposition\"" : "never", "\"ignored\""));
                System.exit(scenario.equals("native-error-zero-exit") ? 0 : 1);
            }
            case "malformed" -> System.out.print("not JSON");
            case "empty" -> { }
            case "protocol-version" -> System.out.print(SUCCESS.replace("2.6", "9.0"));
            case "missing-ok" -> System.out.print(SUCCESS.replace("\"ok\":true,", ""));
            case "wrong-ok-type" -> System.out.print(SUCCESS.replace("true", "\"true\""));
            case "missing-data" -> System.out.print("{\"version\":\"2.6\",\"ok\":true,\"command\":\"snapshot\"}");
            case "wrong-command" -> System.out.print(SUCCESS.replace("snapshot", "click"));
            case "both-data-error" -> System.out.print(SUCCESS.replace("\"data\":", "\"error\":{},\"data\":"));
            case "trailing-json" -> System.out.print(SUCCESS + "{}");
            case "duplicate-ok" -> System.out.print(SUCCESS.replace("\"ok\":true", "\"ok\":false,\"ok\":true"));
            case "nonzero" -> { System.out.print(SUCCESS); System.exit(7); }
            default -> { System.err.print("diagnostic"); System.out.print(SUCCESS); }
        }
    }
    private static String encoded(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
