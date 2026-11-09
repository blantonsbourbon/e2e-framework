package dev.e2e.desktop;

import java.nio.file.*;
import java.util.*;

/** Portable process-contract fixture, not a Windows control simulator. */
public final class FakeEvidenceCli {
    public static void main(String[] args) throws Exception {
        String scenario = args[0], command = args[1];
        System.err.print("fixture diagnostic for " + command + (scenario.equals("sensitive") ? System.getenv("TICKET14_DESKTOP_PASSWORD") : ""));
        if (command.equals("screenshot")) {
            if (scenario.equals("sensitive")) {
                Files.writeString(Path.of(System.getenv("AGENT_DESKTOP_HOME")).resolve("screenshot-ran"), "unsafe capture attempted");
                throw new IllegalStateException("Sensitive screenshot must not be invoked");
            }
            if (scenario.equals("screenshot-fails")) throw new IllegalStateException("screenshot unavailable");
            Path target = Path.of(args[2]);
            Files.writeString(target, "screenshot process-contract bytes");
            success(command, "{\"format\":\"png\",\"width\":10,\"height\":10}");
        } else if (command.equals("status")) {
            success(command, "{\"platform\":\"windows\",\"version\":\"1.2.0\",\"permissions\":{\"accessibility\":\""
                + (scenario.equals("denied") ? "denied" : "granted") + "\",\"automation\":\"not_required\"},\"supported_surfaces\":[\"window\"]}");
        } else FakeDesktopModelCli.main(args);
    }
    private static void success(String command, String data) {
        System.out.print("{\"version\":\"2.6\",\"ok\":true,\"command\":\"" + command + "\",\"data\":" + data + "}");
    }
}
