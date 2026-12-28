package io.github.aadityauniyal.rearview.admin;

import java.io.Console;
import java.util.Optional;

/** Questions asked at the server's console, the one place an admin can be made without signing in. */
public interface Prompt {

    /** A line of text, or null at the end of input. */
    String line(String question);

    /** A password, not echoed; null at the end of input. */
    char[] password(String question);

    /** The console the server was started from, if there is one: none when started by a service manager. */
    static Optional<Prompt> console() {
        Console console = System.console();
        if (console == null) {
            return Optional.empty();
        }
        return Optional.of(new Prompt() {
            @Override
            public String line(String question) {
                return console.readLine("%s", question);
            }

            @Override
            public char[] password(String question) {
                return console.readPassword("%s", question);
            }
        });
    }
}
