package io.github.aadityauniyal.rearview.api;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/** A half-open span of time asked for in a request, {@code [from, to)}, checked before any store is read. */
record TimeSpan(Instant from, Instant to) {

    /**
     * Reads {@code from} and {@code to} as ISO-8601 times and checks they make a span no longer than {@code max}
     * that starts no earlier than 1970, answering 400 with a reason otherwise.
     */
    static TimeSpan parse(String fromText, String toText, Duration max) {
        Instant from = time("from", fromText);
        Instant to = time("to", toText);
        if (!to.isAfter(from)) {
            throw new BadRequestException("to must be after from");
        }
        if (Duration.between(from, to).compareTo(max) > 0) {
            throw new BadRequestException("from and to must be at most " + max.toHours() + " hours apart");
        }
        if (from.toEpochMilli() < 0) {
            throw new BadRequestException("from must not be before 1970");
        }
        return new TimeSpan(from, to);
    }

    private static Instant time(String name, String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new BadRequestException(name + " must be a time such as 2026-12-21T08:00:00Z");
        }
    }
}
