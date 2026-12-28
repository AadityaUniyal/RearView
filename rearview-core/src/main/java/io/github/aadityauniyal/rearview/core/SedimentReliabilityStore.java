package io.github.aadityauniyal.rearview.core;

import io.github.aadityauniyal.sediment.Cursor;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.Snapshot;
import io.github.aadityauniyal.sediment.WriteBatch;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Arrivals and summaries in Sediment, beside the pings in the same engine.
 *
 * <p>Arrival keys are ordered by route, stop and time, which suits reading a stop's history but not finding
 * everything one hour wrote. So each finished hour also stores a manifest of the routes, directions and stops it
 * wrote. Writing the hour again reads the manifest, deletes exactly those arrivals and summaries, and writes the
 * new ones, the new manifest and the watermark, all in one batch: a crash leaves either the old hour or the new.
 *
 * <p>The store does not own the engine: closing it leaves the engine open for whoever opened it.
 */
public final class SedimentReliabilityStore implements ReliabilityStore {

    private final Sediment db;

    public SedimentReliabilityStore(Sediment db) {
        this.db = db;
    }

    @Override
    public synchronized void finishHour(int feed, long hourStartMillis, List<StopArrival> arrivals,
            List<HourlySummary> summaries) throws IOException {
        ReliabilityStore.checkHour(feed, hourStartMillis, arrivals, summaries);
        long end = hourStartMillis + HourlySummary.HOUR_MILLIS;
        WriteBatch batch = new WriteBatch();
        try (Snapshot snapshot = db.snapshot()) {
            byte[] old = db.get(Keys.hourManifest(feed, hourStartMillis), snapshot);
            if (old != null) {
                Set<List<String>> stops = new LinkedHashSet<>();
                for (ReliabilityCodec.Group group : ReliabilityCodec.decodeManifest(old)) {
                    batch.delete(Keys.hourlySummary(feed, group.routeId(), group.stopId(), hourStartMillis,
                            group.directionId()));
                    stops.add(List.of(group.routeId(), group.stopId()));
                }
                for (List<String> stop : stops) {
                    try (Cursor cursor = db.scan(Keys.stopArrivalsFrom(feed, stop.get(0), stop.get(1),
                            hourStartMillis), Keys.stopArrivalsFrom(feed, stop.get(0), stop.get(1), end), snapshot)) {
                        while (cursor.next()) {
                            batch.delete(cursor.key());
                        }
                    }
                }
            }
            Set<ReliabilityCodec.Group> written = new LinkedHashSet<>();
            for (StopArrival arrival : arrivals) {
                batch.put(Keys.stopArrival(feed, arrival.routeId(), arrival.stopId(), arrival.arrivalMillis(),
                        arrival.vehicleId()), ReliabilityCodec.encodeArrival(arrival));
                written.add(new ReliabilityCodec.Group(arrival.routeId(), arrival.directionId(), arrival.stopId()));
            }
            for (HourlySummary summary : summaries) {
                batch.put(Keys.hourlySummary(feed, summary.routeId(), summary.stopId(), hourStartMillis,
                        summary.directionId()), ReliabilityCodec.encodeSummary(summary));
                written.add(new ReliabilityCodec.Group(summary.routeId(), summary.directionId(), summary.stopId()));
            }
            batch.put(Keys.hourManifest(feed, hourStartMillis),
                    ReliabilityCodec.encodeManifest(new ArrayList<>(written)));
            byte[] mark = db.get(Keys.watermark(feed), snapshot);
            if (mark == null || ByteBuffer.wrap(mark).getLong() < end) {
                batch.put(Keys.watermark(feed), ByteBuffer.allocate(8).putLong(end).array());
            }
        }
        // Puts after deletes win inside a batch, so an arrival that is both old and new stays.
        db.write(batch);
    }

    @Override
    public List<StopArrival> arrivals(int feed, String routeId, String stopId, long fromMillis, long toMillis)
            throws IOException {
        List<StopArrival> out = new ArrayList<>();
        if (fromMillis >= toMillis) {
            return out;
        }
        try (Cursor cursor = db.scan(Keys.stopArrivalsFrom(feed, routeId, stopId, Math.max(0, fromMillis)),
                Keys.stopArrivalsFrom(feed, routeId, stopId, toMillis))) {
            while (cursor.next()) {
                out.add(ReliabilityCodec.decodeArrival(Keys.readStopArrival(cursor.key()), cursor.value()));
            }
        }
        return out;
    }

    @Override
    public List<HourlySummary> summaries(int feed, String routeId, String stopId, long fromMillis, long toMillis)
            throws IOException {
        List<HourlySummary> out = new ArrayList<>();
        long from = HourlySummary.hourOf(Math.max(0, fromMillis));
        if (from < fromMillis) {
            from += HourlySummary.HOUR_MILLIS;
        }
        if (from >= toMillis) {
            return out;
        }
        long to = HourlySummary.hourOf(toMillis - 1) + HourlySummary.HOUR_MILLIS;
        try (Cursor cursor = db.scan(Keys.hourlySummariesFrom(feed, routeId, stopId, from),
                Keys.hourlySummariesFrom(feed, routeId, stopId, to))) {
            while (cursor.next()) {
                out.add(ReliabilityCodec.decodeSummary(Keys.readHourlySummary(cursor.key()), cursor.value()));
            }
        }
        return out;
    }

    @Override
    public OptionalLong watermark(int feed) throws IOException {
        byte[] mark = db.get(Keys.watermark(feed));
        return mark == null ? OptionalLong.empty() : OptionalLong.of(ByteBuffer.wrap(mark).getLong());
    }

    @Override
    public void close() {
    }
}
