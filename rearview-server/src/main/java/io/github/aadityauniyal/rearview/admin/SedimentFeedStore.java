package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.core.KeySpace;
import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.sediment.Cursor;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Feeds in the server's own key range of the engine, so they come back after a restart or a crash. Every change is
 * synced before it is reported done, as an admin expects a saved feed to stay saved.
 */
public final class SedimentFeedStore implements FeedStore {

    private static final byte VERSION = 1;

    private final Sediment engine;
    private final int firstNumber;

    /** @param firstNumber the first feed number to give out in a new store */
    public SedimentFeedStore(Sediment engine, int firstNumber) {
        this.engine = engine;
        this.firstNumber = firstNumber;
    }

    @Override
    public List<FeedSettings> all() throws IOException {
        byte[] prefix = Keys.spacePrefix(Keys.SERVER, KeySpace.FEEDS);
        List<FeedSettings> feeds = new ArrayList<>();
        try (Cursor cursor = engine.scan(prefix, Keys.prefixEnd(prefix))) {
            while (cursor.next()) {
                feeds.add(decode(Keys.readFeedSettings(cursor.key()), cursor.value()));
            }
        }
        feeds.sort((a, b) -> a.id().compareTo(b.id()));
        return feeds;
    }

    @Override
    public void put(FeedSettings settings) throws IOException {
        engine.put(Keys.feedSettings(settings.id()), encode(settings));
        engine.sync();
    }

    @Override
    public void remove(String feedId) throws IOException {
        engine.delete(Keys.feedSettings(feedId));
        engine.sync();
    }

    @Override
    public synchronized int takeNumber() throws IOException {
        byte[] stored = engine.get(Keys.nextFeedNumber());
        int number = stored == null ? firstNumber : ByteBuffer.wrap(stored).getInt();
        if (number >= Keys.SERVER) {
            throw new IOException("every feed number has been given out");
        }
        engine.put(Keys.nextFeedNumber(), ByteBuffer.allocate(4).putInt(number + 1).array());
        engine.sync();
        return number;
    }

    static byte[] encode(FeedSettings settings) throws IOException {
        Feed feed = settings.feed();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeInt(settings.number());
            out.writeUTF(settings.slug());
            out.writeUTF(feed.city());
            out.writeUTF(feed.agency());
            out.writeUTF(feed.staticGtfsUrl().toString());
            out.writeUTF(feed.liveUrl().toString());
            out.writeUTF(feed.keyPlacement().name());
            out.writeUTF(feed.keyName());
            out.writeLong(feed.pollInterval().toMillis());
            out.writeUTF(feed.licenceNote());
            out.writeUTF(feed.status().name());
            out.writeLong(settings.addedAt().toEpochMilli());
            out.writeLong(settings.changedAt().toEpochMilli());
        }
        return bytes.toByteArray();
    }

    static FeedSettings decode(String id, byte[] value) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(value))) {
            if (in.readByte() != VERSION) {
                throw new IOException("feed " + id + " is stored in a form this version cannot read");
            }
            int number = in.readInt();
            String slug = in.readUTF();
            String city = in.readUTF();
            String agency = in.readUTF();
            URI staticUrl = URI.create(in.readUTF());
            URI liveUrl = URI.create(in.readUTF());
            KeyPlacement placement = KeyPlacement.valueOf(in.readUTF());
            String keyName = in.readUTF();
            Duration interval = Duration.ofMillis(in.readLong());
            String licence = in.readUTF();
            FeedStatus status = FeedStatus.valueOf(in.readUTF());
            Instant added = Instant.ofEpochMilli(in.readLong());
            Instant changed = Instant.ofEpochMilli(in.readLong());
            if (in.read() != -1) {
                throw new IOException("feed " + id + " has bytes after its settings");
            }
            return new FeedSettings(new Feed(id, city, agency, staticUrl, liveUrl, placement, keyName, interval,
                    licence, status), number, slug, added, changed);
        } catch (IllegalArgumentException e) {
            throw new IOException("feed " + id + " is stored with settings this version refuses: "
                    + e.getMessage(), e);
        }
    }
}
