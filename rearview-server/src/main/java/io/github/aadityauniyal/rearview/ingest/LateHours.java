package io.github.aadityauniyal.rearview.ingest;

import io.github.aadityauniyal.rearview.core.Ping;
import java.io.IOException;
import java.util.List;

/**
 * Tells reliability about pings for hours already finished, so those hours are summarized again.
 *
 * <p>The ingester calls {@link #beforeWrite} before storing a snapshot and {@link #afterWrite} after. Marking
 * first means a crash between the two can cause an extra recomputation but never a missed one. Marking again
 * afterwards gives the hour a new mark value, so a recomputation that read the pings before they were stored
 * cannot clear the mark.
 */
public interface LateHours {

    /** For an ingester with no reliability attached. */
    LateHours NONE = new LateHours() {
        @Override
        public int beforeWrite(List<Ping> pings) {
            return 0;
        }

        @Override
        public void afterWrite(List<Ping> pings) {
        }
    };

    /** Marks the finished hours these pings fall in, and says how many of the pings are late. */
    int beforeWrite(List<Ping> pings) throws IOException;

    /** Marks those hours again, now that the pings are stored. Called only if some were late. */
    void afterWrite(List<Ping> pings) throws IOException;
}
