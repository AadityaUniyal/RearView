package io.github.aadityauniyal.sediment.internal;

import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Names of the files in a database directory. File numbers only grow, so they also give creation order. */
public final class FileNames {

    /** Held for as long as a database is open, so a second process cannot open it too. */
    public static final String LOCK = "LOCK";

    private static final Pattern LOG = Pattern.compile("(\\d{6,})\\.log");

    private FileNames() {
    }

    public static String log(long number) {
        return String.format("%06d.log", number);
    }

    /** The number of a write-ahead log file, or empty if {@code name} is not one. */
    public static OptionalLong parseLog(String name) {
        Matcher matcher = LOG.matcher(name);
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
