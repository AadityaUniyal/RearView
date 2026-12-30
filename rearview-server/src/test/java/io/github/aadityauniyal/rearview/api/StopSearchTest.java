package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.util.List;
import org.junit.jupiter.api.Test;

class StopSearchTest {

    private static final StopSearch SEARCH = new StopSearch(List.of(
            stop("isbt", "Kashmere Gate ISBT"),
            stop("gate2", "Gate No. 2"),
            stop("gate10", "Gate No. 10"),
            stop("ito", "ITO"),
            stop("hindi", "कश्मीरी गेट"),
            stop("lajpat", "Lajpat Nagar")));

    private static Stop stop(String id, String name) {
        return new Stop(id, name, 28.6, 77.2);
    }

    private static List<String> ids(StopSearch.Matches matches) {
        return matches.stops().stream().map(Stop::id).toList();
    }

    @Test
    void wordsMatchInAnyOrderAsTheStartsOfWordsWithCaseIgnored() {
        assertEquals(List.of("isbt"), ids(SEARCH.find("gate kash", 10)));
        assertEquals(List.of("isbt"), ids(SEARCH.find("KASHMERE", 10)));
        assertEquals(List.of(), ids(SEARCH.find("ashmere", 10)), "the middle of a word does not match");
        assertEquals(List.of("lajpat"), ids(SEARCH.find("  lajpat,  nag ", 10)), "spaces and commas are not words");
    }

    @Test
    void namesStartingWithTheQueryComeFirstThenNamesInNumberOrder() {
        assertEquals(List.of("gate2", "gate10", "isbt"), ids(SEARCH.find("gate", 10)));
        assertEquals(List.of("gate2", "gate10"), ids(SEARCH.find("gate no", 10)));
    }

    @Test
    void aLimitKeepsTheBestAndTheTotalCountsThemAll() {
        StopSearch.Matches matches = SEARCH.find("gate", 2);
        assertEquals(List.of("gate2", "gate10"), ids(matches));
        assertEquals(3, matches.total());
        assertEquals(List.of("gate2"), ids(SEARCH.find("gate", 1)));
    }

    @Test
    void aBlankQueryListsEveryStopByName() {
        StopSearch.Matches all = SEARCH.find(" ", 100);
        assertEquals(6, all.total());
        assertEquals(List.of("gate2", "gate10", "ito", "isbt", "lajpat", "hindi"), ids(all));
    }

    @Test
    void devanagariNamesKeepTheirVowelSigns() {
        assertEquals(List.of("कश्मीरी", "गेट"), StopSearch.words("कश्मीरी गेट"));
        assertEquals(List.of("hindi"), ids(SEARCH.find("कश्मीरी", 10)));
        assertEquals(List.of("hindi"), ids(SEARCH.find("गे", 10)), "the start of a word, sign included");
        assertEquals(List.of(), ids(SEARCH.find("ग्", 10)), "a different sign is a different letter");
    }

    @Test
    void lettersTypedInAnotherFormStillMatch() {
        assertEquals(List.of("10"), StopSearch.words("１０"), "full-width digits");
        assertEquals(List.of("gate10"), ids(SEARCH.find("gate no １０", 10)));
    }
}
