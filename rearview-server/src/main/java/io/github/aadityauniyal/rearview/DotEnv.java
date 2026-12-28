package io.github.aadityauniyal.rearview;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The server's environment, with a local {@code .env} file filling in what the real environment leaves out, so a
 * developer can keep the master key in a git-ignored file. A variable set in the real environment wins.
 */
final class DotEnv {

    private DotEnv() {
    }

    /** {@code environment} with the variables of {@code file} it does not have; a missing file adds nothing. */
    static Map<String, String> withFile(Map<String, String> environment, Path file) throws IOException {
        Map<String, String> merged = new HashMap<>();
        if (Files.isRegularFile(file)) {
            merged.putAll(parse(Files.readAllLines(file, StandardCharsets.UTF_8)));
        }
        merged.putAll(environment);
        return merged;
    }

    /** {@code NAME=value} lines; blank lines, {@code #} comments and an {@code export } prefix are allowed. */
    static Map<String, String> parse(List<String> lines) {
        Map<String, String> variables = new HashMap<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).strip();
            }
            int equals = line.indexOf('=');
            if (equals <= 0) {
                // Not echoed: the line may hold a secret.
                throw new IllegalArgumentException(".env has a line that is not NAME=value");
            }
            String value = line.substring(equals + 1).strip();
            if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                    || value.startsWith("'") && value.endsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }
            variables.put(line.substring(0, equals).strip(), value);
        }
        return variables;
    }
}
