package dev.e2e.desktop;

import java.nio.file.*;
import java.util.*;

/** Native v1.2.0 syntax and v2.6 payload contract, served by a real Java process. */
public final class FakeDesktopModelCli {
    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        String command = args[1];
        List<String> flags = Arrays.asList(args).subList(2, args.length);
        String window = "{\"id\":\"w-42-1\",\"title\":\"Document\",\"app_name\":\"Fixture\",\"pid\":42,\"process_instance\":\"boot:42\",\"visible\":true,\"accessible\":true}";
        Path root = Path.of(System.getenv("AGENT_DESKTOP_HOME"));
        Files.createDirectories(root);
        Path stored = root.resolve("value");
        String value = Files.exists(stored) ? Files.readString(stored) : "before";
        String data;
        switch (command) {
            case "version" -> data = "{\"version\":\"1.2.0\",\"target\":\"x86_64\",\"os\":\"linux\"}";
            case "launch" -> {
                require(flags.containsAll(List.of("--no-attach", "--arg=--fixture", "--arg=literal value")));
                require(flags.get(0).replace('\\', '/').endsWith("C:/Fixture App/fixture.exe"));
                data = "{\"app\":\"Fixture\",\"pid\":42,\"process_instance\":\"boot:42\"}";
            }
            case "list-apps" -> data = "{\"apps\":[{\"name\":\"Fixture\",\"pid\":42,\"process_instance\":\"boot:42\"}]}";
            case "list-windows" -> { require(flags.containsAll(List.of("--app", "Fixture"))); data = "[" + window + (scenario.equals("twin-windows") ? "," + window.replace("w-42-1", "w-42-2") : "") + "]"; }
            case "snapshot" -> {
                if (scenario.equals("close") && Files.exists(root.resolve("closed"))) {
                    error(command, "WINDOW_NOT_FOUND", "not_delivered", false); return;
                }
                require(flags.containsAll(List.of("--app", "Fixture", "--window-id", "w-42-1")));
                Path count = root.resolve("snapshot-count");
                int n = Files.exists(count) ? Integer.parseInt(Files.readString(count)) + 1 : 1;
                Files.writeString(count, Integer.toString(n));
                if (scenario.equals("depth") && flags.contains("--max-depth")) require(flags.get(flags.indexOf("--max-depth") + 1).equals("1"));
                if (scenario.equals("delayed") && n >= 3) value = "ready";
                data = "{\"app\":\"Fixture\",\"snapshot_id\":\"s" + n + "\",\"complete\":true,\"window\":" + window
                    + ",\"tree\":{\"role\":\"window\",\"children\":[{\"role\":\"textfield\",\"name\":\"Order\",\"value\":\"before\",\"native_id\":{\"kind\":\"automation_id\",\"value\":\"order-id\"},\"ref_id\":\"@s" + n + ":e1\"}]}}";
            }
            case "scroll", "scroll-to" -> {
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                require(flags.get(flags.size() - 2).equals("--timeout-ms"));
                require(!flags.contains("--headed"));
                if (command.equals("scroll")) {
                    require(flags.size() == 7 && flags.get(1).equals("--direction") && flags.get(2).equals("down")
                            && flags.get(3).equals("--amount") && flags.get(4).equals("2"));
                    Files.writeString(stored, "Scrolled");
                } else {
                    require(flags.size() == 3);
                    Files.writeString(stored, "Visible");
                    Files.writeString(root.resolve("visible"), "true");
                }
                data = "{\"action\":\"" + command + "\",\"disposition\":{\"delivery\":\"delivered_unverified\",\"retry\":\"unsafe\"}}";
            }
            case "select" -> {
                require(flags.size() == 5 && flags.get(1).equals("--timeout-ms") && flags.get(3).equals("--"));
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                Files.writeString(stored, flags.get(flags.size() - 1));
                data = "{\"action\":\"select\",\"disposition\":{\"delivery\":\"delivered_verified\",\"retry\":\"unsafe\"}}";
            }
            case "check", "uncheck", "expand", "collapse" -> {
                require(flags.size() == 3 && flags.get(1).equals("--timeout-ms"));
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                if (scenario.startsWith("semantic-")) {
                    require(!Files.exists(root.resolve("semantic-attempt")));
                    Files.writeString(root.resolve("semantic-attempt"), "1");
                    if (scenario.equals("semantic-unsupported")) { error(command, "ACTION_NOT_SUPPORTED", "not_delivered", false); return; }
                    if (scenario.equals("semantic-unsafe")) { error(command, "ACTION_FAILED", "delivered_unverified", false); return; }
                }
                Files.writeString(root.resolve(Set.of("check", "uncheck").contains(command) ? "checked" : "expanded"),
                        Boolean.toString(Set.of("check", "expand").contains(command)));
                data = "{\"action\":\"" + command + "\",\"disposition\":{\"delivery\":\"delivered_unverified\",\"retry\":\"unsafe\"}}";
            }
            case "is" -> {
                require(flags.size() == 3 && flags.get(1).equals("--property"));
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                data = "{\"property\":\"" + flags.get(2) + "\",\"ref\":\"" + flags.get(0) + "\",\"applicable\":"
                    + !scenario.equals("state-unknown") + ",\"result\":"
                    + (scenario.equals("semantic") && Files.exists(root.resolve(flags.get(2))) && Boolean.parseBoolean(Files.readString(root.resolve(flags.get(2))))) + "}";
            }
            case "type" -> {
                require(flags.contains("--headed"));
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                if (scenario.equals("headed-unsupported")) { error(command, "NOT_SUPPORTED", "not_delivered", false); return; }
                require(flags.get(flags.size() - 2).equals("--"));
                Files.writeString(stored, value + flags.get(flags.size() - 1));
                data = "{\"action\":\"type\",\"disposition\":{\"delivery\":\"delivered_unverified\",\"retry\":\"unsafe\"}}";
            }
            case "click" -> {
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e2"));
                Files.writeString(stored, "submitted");
                if (scenario.equals("close")) {
                    require(!Files.exists(root.resolve("closed")));
                    Files.writeString(root.resolve("closed"), "true");
                }
                data = "{\"action\":\"click\",\"disposition\":{\"delivery\":\"delivered_unverified\",\"retry\":\"unsafe\"},\"steps\":[{\"label\":\"Invoke\",\"mechanism\":\"semantic_api\",\"outcome\":\"succeeded\"}]}";
            }
            case "set-value" -> {
                require(flags.size() == 5 && flags.get(1).equals("--timeout-ms") && flags.get(3).equals("--"));
                require(flags.get(0).equals("@s" + Files.readString(root.resolve("snapshot-count")) + ":e1"));
                if (scenario.equals("stale-write") && !Files.exists(root.resolve("write-attempt"))) {
                    Files.writeString(root.resolve("write-attempt"), "1");
                    error(command, "STALE_REF", "not_delivered", true); return;
                }
                if (!scenario.equals("acknowledged-only")) Files.writeString(stored, flags.get(flags.size() - 1));
                data = "{\"action\":\"set-value\",\"disposition\":{\"delivery\":\"delivered_unverified\",\"retry\":\"unsafe\"}}";
            }
            default -> throw new IllegalArgumentException(command);
        }
        if (command.equals("list-windows") && scenario.equals("delayed-window")) {
            Path inventoryCount = root.resolve("inventory-count");
            int n = Files.exists(inventoryCount) ? Integer.parseInt(Files.readString(inventoryCount)) + 1 : 1;
            Files.writeString(inventoryCount, Integer.toString(n));
            if (n < 3) data = "[]";
        }
        if (command.equals("list-apps") && scenario.equals("partial-inventory")) data = "{\"apps\":[],\"complete\":false,\"skipped\":[]}";
        if (command.equals("snapshot")) {
            data = switch (scenario) {
                case "omitted-children" -> data.replace("\"role\":\"window\"", "\"role\":\"window\",\"children_count\":2");
                case "truncated-subtree" -> data.replace("\"role\":\"textfield\"", "\"role\":\"textfield\",\"subtree_truncated\":true");
                case "missing-snapshot-id" -> data.replace("\"snapshot_id\":", "\"ignored\":");
                case "wrong-ref-snapshot" -> data.replace("\"ref_id\":\"@s", "\"ref_id\":\"@wrong");
                case "wrong-app" -> data.replace("\"app\":\"Fixture\"", "\"app\":\"Other\"");
                case "invalid-children" -> data.replace("\"children\":[", "\"children\":{},\"ignored\":[");
                case "invalid-role" -> data.replace("\"role\":\"textfield\"", "\"role\":42");
                case "reused-window" -> data.replace("boot:42", "boot:99");
                default -> data;
            };
        }
        if (command.equals("snapshot") && scenario.equals("label")) {
            data = data.substring(0, data.length()-3) + ",{\"role\":\"statictext\",\"name\":\"Complete\",\"native_id\":{\"kind\":\"automation_id\",\"value\":\"result\"}}]}}";
        }
        if (command.equals("list-windows") && scenario.equals("close") && Files.exists(root.resolve("closed"))) data = "[]";
        if (command.equals("snapshot") && Set.of("submit", "close").contains(scenario)) {
            data = data.substring(0, data.length()-3) + ",{\"role\":\"button\",\"name\":\"Submit\",\"ref_id\":\"@s" + Files.readString(root.resolve("snapshot-count")) + ":e2\"}]}}";
        }
        if (command.equals("snapshot") && scenario.equals("sensitive")) value = System.getenv("TICKET14_DESKTOP_PASSWORD");
        if (command.equals("snapshot")) data = data.replace("\"value\":\"before\"", "\"value\":\"" + value + "\"");
        if (command.equals("check") && scenario.equals("semantic-malformed")) data = data.replace("\"action\":\"check\"", "\"action\":\"click\"");
        if (command.equals("snapshot") && scenario.equals("depth") && flags.contains("--max-depth"))
            data = data.replace("\"role\":\"window\"", "\"role\":\"window\",\"children_count\":2");
        if (command.equals("snapshot") && scenario.equals("partial")) data = data.replace("\"complete\":true", "\"complete\":false,\"truncated\":true,\"nodes_observed\":2");
        if (command.equals("snapshot") && scenario.equals("identity-unproven")) data = data.replace("\"complete\":true", "\"complete\":true,\"identity_unproven\":true");
        if (command.equals("snapshot") && scenario.equals("twins")) data = data.replace("\"children\":[", "\"children\":[{\"role\":\"textfield\",\"name\":\"Order\",\"ref_id\":\"@s1:e2\"},");
        if (command.equals("snapshot") && scenario.equals("hierarchy")) {
            data = data.replace("\"native_id\":{\"kind\":\"automation_id\",\"value\":\"order-id\"},", "");
            data = data.replace("\"children\":[{\"role\":\"textfield\"", "\"children\":[{\"role\":\"group\",\"name\":\"Shipping\",\"children\":[{\"role\":\"textfield\"");
            data = data.substring(0, data.length()-4) + "}]}]}}";
        }
        if (command.equals("is") && Set.of("unknown-read", "unsafe-read", "ambiguous-read", "expired-read", "native-partial",
                "no-recovery-read", "retry-without-fresh", "retry-disabled-read", "persistent-safe-read", "nested-ambiguous-read").contains(scenario)) {
            Path attempt = root.resolve("refusal-attempt");
            int n = Files.exists(attempt) ? Integer.parseInt(Files.readString(attempt)) + 1 : 1;
            Files.writeString(attempt, Integer.toString(n));
            if (n == 1 || (scenario.equals("persistent-safe-read") && n <= 2)) {
                String code = switch (scenario) {
                    case "unknown-read", "unsafe-read" -> "ACTION_FAILED";
                    case "ambiguous-read" -> "AMBIGUOUS_TARGET";
                    case "expired-read" -> "SNAPSHOT_NOT_FOUND";
                    case "native-partial", "nested-ambiguous-read" -> "TIMEOUT";
                    default -> "STALE_REF";
                };
                String delivery = scenario.equals("unknown-read") ? "unknown" : scenario.equals("unsafe-read") ? "delivery_uncertain" : "not_delivered";
                String details = scenario.equals("nested-ambiguous-read") ? ",\"details\":{\"refusal\":{\"code\":\"AMBIGUOUS_TARGET\",\"message\":\"identical twins\",\"details\":{\"kind\":\"saved_ref_ambiguous\",\"retryable\":false}}}"
                    : scenario.equals("native-partial") ? ",\"details\":{\"kind\":\"locator_incomplete\"}"
                    : scenario.equals("retry-disabled-read") ? ",\"details\":{\"retryable\":false}" : "";
                error(command, code, delivery, !Set.of("unknown-read", "unsafe-read", "expired-read", "no-recovery-read", "native-partial").contains(scenario), details, !scenario.equals("retry-without-fresh"));
                return;
            }
        }
        if (command.equals("is") && scenario.equals("safe-read")) {
            Path attempt = root.resolve("read-attempt");
            if (!Files.exists(attempt)) {
                Files.writeString(attempt, Files.readString(root.resolve("snapshot-count")));
                error(command, "STALE_REF", "not_delivered", true); return;
            }
            require(!Files.readString(attempt).equals(Files.readString(root.resolve("snapshot-count"))));
        }
        System.out.print("{\"version\":\"2.6\",\"ok\":true,\"command\":\"" + command + "\",\"data\":" + data + "}");
    }
    private static void error(String command, String code, String delivery, boolean recovery) {
        error(command, code, delivery, recovery, "", true);
    }
    private static void error(String command, String code, String delivery, boolean recovery, String details, boolean fresh) {
        String retry = delivery.equals("not_delivered") ? "safe" : delivery.equals("unknown") ? "unknown" : "unsafe";
        System.out.print("{\"version\":\"2.6\",\"ok\":false,\"command\":\"" + command + "\",\"error\":{\"code\":\"" + code
            + "\",\"message\":\"native refusal\",\"disposition\":{\"delivery\":\"" + delivery + "\",\"retry\":\"" + retry + "\"}"
            + (recovery ? ",\"recovery\":{\"strategy\":\"refresh_snapshot_then_retry_original\",\"retryable\":true,\"requires_fresh_snapshot\":" + fresh + "}" : "") + details + "}}");
    }
    private static void require(boolean value) { if (!value) throw new IllegalArgumentException("Invalid native CLI arguments"); }
}
