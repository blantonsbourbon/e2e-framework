package dev.e2e.desktop;
import java.util.*;
/** Real subprocess serving documented native JSON, never a production UI substitute. */
public final class FakeLifecycleCli {
    public static void main(String[] args) throws Exception {
        String scenario = args[0], command = args[1];
        String data = command.equals("version")
                ? "{\"version\":\"" + (scenario.equals("bad-version") ? "0.0.1" : "1.2.0") + "\",\"os\":\"windows\",\"target\":\"x86_64\"}"
                : "{\"platform\":\"" + (scenario.equals("wrong-platform") ? "linux" : "windows")
                    + "\",\"version\":\"1.2.0\",\"permissions\":{\"accessibility\":\""
                    + (scenario.equals("denied") ? "denied" : "granted")
                    + "\",\"automation\":\"not_required\"},\"supported_surfaces\":"
                    + (scenario.equals("empty") ? "[]" : "[\"window\"]") + "}";
        if (command.equals("list-apps")) {
            if (scenario.equals("inventory-fails")) {
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(2).toNanos();
                var marker = java.nio.file.Path.of(System.getenv("AGENT_DESKTOP_HOME"), "pid");
                while (!java.nio.file.Files.exists(marker) && System.nanoTime() < deadline) Thread.sleep(5);
                data = "{}";
            }
            else {
                var marker = java.nio.file.Path.of(System.getenv("AGENT_DESKTOP_HOME"), "pid");
                String pid = java.nio.file.Files.exists(marker) ? java.nio.file.Files.readString(marker) : "1";
                data = "{\"apps\":[{\"name\":\"Child\",\"pid\":" + pid + ",\"process_instance\":\"child:" + pid + "\"}]}";
            }
        }
        if (scenario.equals("malformed") && command.equals("status")) data = "{}";
        System.out.println("{\"version\":\"" + (scenario.equals("bad-protocol") ? "9.9" : "2.6")
                + "\",\"ok\":true,\"command\":\"" + command + "\",\"data\":" + data + "}");
    }
}
