package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FirstAdminTest {

    private final AdminAccounts accounts = new AdminAccounts(new PasswordHasher(1_000),
            new SignInThrottle(new MutableClock(Instant.EPOCH)));
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    /** Answers given in order; a null answer is the end of input. */
    private static Prompt answering(String... answers) {
        Deque<Optional<String>> queue = new ArrayDeque<>();
        for (String answer : answers) {
            queue.add(Optional.ofNullable(answer));
        }
        return new Prompt() {
            @Override
            public String line(String question) {
                return queue.isEmpty() ? null : queue.poll().orElse(null);
            }

            @Override
            public char[] password(String question) {
                String answer = line(question);
                return answer == null ? null : answer.toCharArray();
            }
        };
    }

    private boolean create(Prompt prompt, Optional<String> name) throws IOException {
        return FirstAdmin.create(accounts, prompt, name, new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String said() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void createsAnAdminFromANameAndAPasswordTypedTwice() throws IOException {
        assertTrue(create(answering(" asha ", "correct horse battery", "correct horse battery"), Optional.empty()));
        assertTrue(accounts.signIn("asha", "correct horse battery".toCharArray()).ok());
        assertFalse(said().contains("correct horse"), "the password is never echoed");
    }

    @Test
    void asksAgainAfterABadNameAShortPasswordOrTwoThatDiffer() throws IOException {
        assertFalse(create(answering("Asha", "asha", "short", "asha", "correct horse battery",
                "correct horse batterY", "asha", "correct horse battery", "correct horse battery"), Optional.empty()));
        assertTrue(accounts.isEmpty(), "three tries are all it gets");
        List<String> problems = List.of("lower-case letters", "at least 12 characters", "the two passwords differ");
        for (String problem : problems) {
            assertTrue(said().contains(problem), problem);
        }
    }

    @Test
    void gettingItRightOnTheThirdTryIsEnough() throws IOException {
        assertTrue(create(answering("Asha", "asha", "short", "asha", "correct horse battery",
                "correct horse battery"), Optional.empty()));
        assertTrue(said().contains("created admin asha"));
    }

    @Test
    void stopsAtTheEndOfInput() throws IOException {
        assertFalse(create(answering(), Optional.empty()));
        assertFalse(create(answering("asha", "correct horse battery"), Optional.empty()));
        assertTrue(accounts.isEmpty());
    }

    @Test
    void aNameGivenOnTheCommandLineIsNotAskedFor() throws IOException {
        assertTrue(create(answering("correct horse battery", "correct horse battery"), Optional.of("ravi")));
        assertFalse(create(answering("another long password", "another long password"), Optional.of("ravi")),
                "a taken name given on the command line is not asked for again");
        assertFalse(create(answering(), Optional.of("Ravi")));
        assertEquals(1, said().split("created admin").length - 1);
    }
}
