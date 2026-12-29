package io.github.aadityauniyal.rearview.bench.jmh;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingCodec;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.internal.Block;
import io.github.aadityauniyal.sediment.internal.BlockBuilder;
import io.github.aadityauniyal.sediment.internal.BloomFilter;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.KvIterator;
import io.github.aadityauniyal.sediment.internal.Lookup;
import io.github.aadityauniyal.sediment.internal.Memtable;
import io.github.aadityauniyal.sediment.internal.ValueType;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * The engine's inner loops, each alone, on the keys RearView writes: a bus's ping key and its encoded value.
 *
 * <p>Each call takes the next key from a fixed, shuffled list much larger than one, so caches and branch
 * predictors see a spread of keys, as they do in use, rather than one key again and again.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(2)
@State(Scope.Thread)
public class HotPaths {

    /** Pings in the lists: 5,000 buses, 10 polls each. Also the keys in the Bloom filter, about one file's. */
    static final int KEYS = 50_000;
    static final int BUSES = 5_000;
    /** About as many ping entries as fill Sediment's default memtable. */
    static final int MEMTABLE_ENTRIES = 40_000;

    Ping[] pings;
    byte[][] keys;
    byte[][] values;
    byte[][] absent;
    byte[] filter;
    byte[][] blockKeys;
    byte[][] blockValues;
    Block block;
    Memtable full;
    Memtable filling;
    long sequence;
    /** Where the next call starts in its list; package-private for the test. */
    int next;

    @Setup(Level.Trial)
    public void setUp() throws IOException {
        pings = new Ping[KEYS];
        for (int i = 0; i < KEYS; i++) {
            pings[i] = SyntheticPings.ping(i % BUSES, i / BUSES);
        }
        SyntheticPings.shuffle(pings, 42);
        keys = new byte[KEYS][];
        values = new byte[KEYS][];
        absent = new byte[KEYS][];
        for (int i = 0; i < KEYS; i++) {
            Ping ping = pings[i];
            keys[i] = Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis());
            values[i] = PingCodec.encodeValue(ping);
            // Buses this table never saw, at the same times.
            absent[i] = Keys.vehiclePing(ping.feed(), SyntheticPings.vehicle(BUSES + i % BUSES),
                    ping.timestampMillis());
        }
        filter = BloomFilter.build(Arrays.asList(keys), Options.defaults().bloomBitsPerKey());

        // One data block, as a table file holds them: one bus's pings in key order, each under its internal key.
        Options options = Options.defaults();
        BlockBuilder builder = new BlockBuilder(options.restartInterval(), InternalKey.ENCODED_ORDER);
        List<byte[]> inBlock = new ArrayList<>();
        List<byte[]> blockValueList = new ArrayList<>();
        for (int n = 0; builder.estimatedSize() < options.blockSize(); n++) {
            Ping ping = SyntheticPings.ping(7, n);
            byte[] internal = new InternalKey(Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis()),
                    n + 1, ValueType.VALUE).encode();
            byte[] value = PingCodec.encodeValue(ping);
            builder.add(internal, value);
            inBlock.add(internal);
            blockValueList.add(value);
        }
        block = new Block(builder.finish(), InternalKey.ENCODED_ORDER);
        blockKeys = inBlock.toArray(new byte[0][]);
        blockValues = blockValueList.toArray(new byte[0][]);

        full = new Memtable();
        for (int i = 0; i < MEMTABLE_ENTRIES; i++) {
            full.add(++sequence, ValueType.VALUE, keys[i], values[i]);
        }
        filling = new Memtable();
    }

    int nextIndex(int length) {
        int i = next++ % length;
        if (next == Integer.MAX_VALUE) {
            next = 0;
        }
        return i;
    }

    /** A key the file holds: the filter must say it may be there. */
    @Benchmark
    public boolean bloomFilterHit() {
        return BloomFilter.mayContain(filter, keys[nextIndex(KEYS)]);
    }

    /** A key it does not: the filter rules out most, so the file is never read for them. */
    @Benchmark
    public boolean bloomFilterMiss() {
        return BloomFilter.mayContain(filter, absent[nextIndex(KEYS)]);
    }

    /** A write's step into memory: one ping put in the sorted memtable, which is swapped for an empty one when full. */
    @Benchmark
    public Memtable memtableAdd() {
        if (filling.size() >= MEMTABLE_ENTRIES) {
            filling = new Memtable();
        }
        int i = nextIndex(KEYS);
        filling.add(++sequence, ValueType.VALUE, keys[i], values[i]);
        return filling;
    }

    /** A read's first stop: the newest version of a key in a full memtable. */
    @Benchmark
    public Lookup memtableGet() {
        return full.get(keys[nextIndex(MEMTABLE_ENTRIES)], InternalKey.MAX_SEQUENCE);
    }

    /** Finding a key inside one data block of the default size, from its restart points. */
    @Benchmark
    public byte[] blockSeek() throws IOException {
        KvIterator iterator = block.iterator();
        iterator.seek(blockKeys[nextIndex(blockKeys.length)]);
        return iterator.value();
    }

    /** Turning a ping into its key and value, as every write does. */
    @Benchmark
    public byte[] encodePing() {
        Ping ping = pings[nextIndex(KEYS)];
        byte[] key = Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis());
        byte[] value = PingCodec.encodeValue(ping);
        return key.length > value.length ? key : value;
    }

    /** Turning a stored value back into a ping, as every query does for each ping it returns. */
    @Benchmark
    public Ping decodePing() {
        int i = nextIndex(KEYS);
        Ping ping = pings[i];
        return PingCodec.decode(ping.feed(), ping.vehicleId(), ping.timestampMillis(), values[i]);
    }
}
