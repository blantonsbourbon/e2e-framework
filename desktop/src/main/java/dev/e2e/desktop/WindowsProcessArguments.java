package dev.e2e.desktop;

import dev.e2e.core.ConfigException;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Adapts literal arguments to JDK 17's Windows CreateProcess encoding, without a shell. */
final class WindowsProcessArguments {
    private WindowsProcessArguments() { }

    static List<String> literal(List<String> command) {
        if (File.separatorChar != '\\') return command;
        boolean legacy = !"false".equalsIgnoreCase(System.getProperty("jdk.lang.Process.allowAmbiguousCommands"));
        var result = new ArrayList<String>(command.size());
        result.add(command.get(0)); // ProcessBuilder owns executable path quoting and PATH lookup.
        for (String argument : command.subList(1, command.size())) {
            if (legacy) result.add(quoted(argument));
            else {
                // Strict ProcessBuilder encodes interior quotes, but consumes caller-supplied
                // outer quotes as syntax. Refuse that lossy form rather than changing its value.
                if (argument.length() >= 2 && argument.startsWith("\"") && argument.endsWith("\"")) {
                    throw new ConfigException("Literal outer quotes require the default Windows JDK process encoding "
                            + "(jdk.lang.Process.allowAmbiguousCommands=true)");
                }
                result.add(argument);
            }
        }
        return result;
    }

    private static String quoted(String value) {
        // Legacy ProcessBuilder passes an explicitly quoted argument through unchanged. Encode
        // quotes and adjacent/trailing backslashes for the native Windows argv parser ourselves.
        var result = new StringBuilder("\"");
        int backslashes = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\\') backslashes++;
            else {
                result.append("\\".repeat(character == '"' ? backslashes * 2 + 1 : backslashes));
                result.append(character);
                backslashes = 0;
            }
        }
        return result.append("\\".repeat(backslashes * 2)).append('"').toString();
    }
}
