package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Finds a city's stops by name the way people type one: words in any order, each the start of a word in the
 * name, with case ignored. Stops whose name starts with the whole query come first; otherwise stops keep the
 * order of their names, numbers in number order.
 *
 * <p>Words are runs of letters, digits and combining marks, so a Devanagari name keeps its vowel signs and
 * "कश्मीरी गेट" is two words, as it reads. A city has thousands of stops, not millions, so a search looks at each
 * of them in turn.
 */
public final class StopSearch {

    /** How many stops matched, and the first of them, best first. */
    public record Matches(int total, List<Stop> stops) {
    }

    private record Entry(Stop stop, String folded, List<String> words) {
    }

    private final List<Entry> entries;

    public StopSearch(Collection<Stop> stops) {
        this.entries = stops.stream()
                .sorted(Comparator.comparing(Stop::name, TimetableIndex::natural).thenComparing(Stop::id))
                .map(stop -> {
                    List<String> words = words(stop.name());
                    return new Entry(stop, String.join(" ", words), words);
                })
                .toList();
    }

    /** The stops whose names match {@code query}, at most {@code limit} of them; every stop for a blank query. */
    public Matches find(String query, int limit) {
        List<String> wanted = words(query);
        String whole = String.join(" ", wanted);
        List<Stop> starts = new ArrayList<>();
        List<Stop> others = new ArrayList<>();
        for (Entry entry : entries) {
            if (!wanted.stream().allMatch(w -> entry.words().stream().anyMatch(word -> word.startsWith(w)))) {
                continue;
            }
            (entry.folded().startsWith(whole) ? starts : others).add(entry.stop());
        }
        int total = starts.size() + others.size();
        List<Stop> best = new ArrayList<>(starts.subList(0, Math.min(limit, starts.size())));
        best.addAll(others.subList(0, Math.min(limit - best.size(), others.size())));
        return new Matches(total, List.copyOf(best));
    }

    /** A name's words, folded so that the same letters typed another way still match. */
    static List<String> words(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        folded.codePoints().forEach(c -> {
            if (isWordPart(c)) {
                word.appendCodePoint(c);
            } else if (!word.isEmpty()) {
                words.add(word.toString());
                word.setLength(0);
            }
        });
        if (!word.isEmpty()) {
            words.add(word.toString());
        }
        return words;
    }

    private static boolean isWordPart(int c) {
        int type = Character.getType(c);
        return Character.isLetterOrDigit(c) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }
}
