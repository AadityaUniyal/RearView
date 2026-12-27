package io.github.aadityauniyal.sediment.internal;

import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Names of the files in a database directory. One counter numbers logs, tables and manifests alike, so numbers
 * never repeat and a larger number always means a newer file.
 */
public final class FileNames {

    /** Held for as long as a database is open, so a second process cannot open it too. */
    public static final String LOCK = "LOCK";

    /** Names the live manifest. Replaced atomically through {@link #CURRENT_TEMP}. */
    public static final String CURRENT = "CURRENT";
    public static final String CURRENT_TEMP = "CURRENT.tmp";

    private static final Pattern LOG = Pattern.compile("(\\d{6,})\\.log");
    private static final Pattern TABLE = Pattern.compile("(\\d{6,})\\.sst");
    private static final Pattern MANIFEST = Pattern.compile("MANIFEST-(\\d{6,})");

    private FileNames() {
    }

    public static String log(long number) {
        return String.format("%06d.log", number);
    }

    public static String table(long number) {
        return String.format("%06d.sst", number);
    }

    public static String manifest(long number) {
        return String.format("MANIFEST-%06d", number);
    }

    /** The number of a write-ahead log file, or empty if {@code name} is not one. */
    public static OptionalLong parseLog(String name) {
        return parse(LOG, name);
    }

    public static OptionalLong parseTable(String name) {
        return parse(TABLE, name);
    }

    public static OptionalLong parseManifest(String name) {
        return parse(MANIFEST, name);
    }

    /** The number of any numbered file: log, table or manifest. */
    public static OptionalLong parseAny(String name) {
        OptionalLong number = parseLog(name);
        if (number.isEmpty()) {
            number = parseTable(name);
        }
        return number.isPresent() ? number : parseManifest(name);
    }

    private static OptionalLong parse(Pattern pattern, String name) {
        Matcher matcher = pattern.matcher(name);
        if (!matcher.matches()) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException tooLong) {
            return OptionalLong.empty();
        }
    }
}
