package io.github.aadityauniyal.rearview.bench;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.rearview.stores.RocksDbPingStore;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.RecoveryReport;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * How long a store takes to open after the process writing to it was killed, and whether it kept every write that
 * had returned.
 *
 * <p>A child JVM opens the store as RearView runs it, writes {@code snapshots} polls of {@value #BUSES} buses, one
 * batch per poll, says how many it wrote, and halts at once: no close, no sync, no shutdown hooks, as when the
 * process is killed. This process then times opening the store again, which replays whatever the write-ahead log
 * holds that had not reached a table file, and reads every bus's track to count what is missing. The operating
 * system keeps running, so this is a crashed process, not a power cut: data the store had handed to the OS but not
 * forced to disk is still there.
 */
final class CrashRecovery {

    static final int BUSES = 1_000;
    static final int FEED = 1;
    static final long START_MILLIS = 1_772_420_400_000L;
    static final long POLL_MILLIS = 10_000;
    /** What the child exits with when it halted as planned. */
    static final int HALTED = 37;

    /** One crash and reopen. */
    record Trial(StoreKind store, long memtableBytes, long pingsWritten, long logBytes, double openMillis,
            long pingsFound, String report) {

        long lost() {
            return pingsWritten - pingsFound;
        }
    }

    private CrashRecovery() {
    }

    static Ping ping(int bus, int poll) {
        long time = START_MILLIS + poll * POLL_MILLIS;
        return new Ping(FEED, String.format(Locale.ROOT, "DL1PC%04d", bus), time, 28_600_000 + bus * 10 + poll,
                77_200_000 - bus * 10 + poll, (bus * 37 + poll) % 36_000, 600 + poll % 900, "R" + bus % 300,
                "T" + bus, time + 4_000, false);
    }

    /** The store as RearView runs it; {@code memtableBytes} 0 keeps the store's own default. */
    static PingStore open(StoreKind store, Path dir, long memtableBytes) throws IOException {
        return switch (store) {
            case SEDIMENT -> {
                Options options = Options.defaults().withSyncMode(SyncMode.NONE);
                yield SedimentPingStore.open(dir, memtableBytes > 0 ? options.withMemtableBytes(memtableBytes)
                        : options);
            }
            case ROCKSDB -> {
                if (memtableBytes > 0) {
                    throw new IllegalArgumentException("RocksDB runs with its own write buffer size");
                }
                yield RocksDbPingStore.open(dir);
            }
            default -> throw new IllegalArgumentException("crash recovery is measured for sediment and rocksdb");
        };
    }

    /** The child: writes, reports, and halts without closing. */
    public static void main(String[] args) throws IOException {
        StoreKind store = StoreKind.parse(args[0]);
        Path dir = Path.of(args[1]);
        int snapshots = Integer.parseInt(args[2]);
        long memtableBytes = Long.parseLong(args[3]);
        PingStore opened = open(store, dir, memtableBytes);
        List<Ping> poll = new ArrayList<>(BUSES);
        for (int n = 0; n < snapshots; n++) {
            poll.clear();
            for (int bus = 0; bus < BUSES; bus++) {
                poll.add(ping(bus, n));
            }
            opened.write(poll);
        }
        System.out.println("wrote " + (long) snapshots * BUSES);
        System.out.flush();
        Runtime.getRuntime().halt(HALTED);
    }

    /** Runs one crash in a child JVM into {@code dir}, which must be new, then reopens it here. */
    static Trial trial(StoreKind store, Path dir, int snapshots, long memtableBytes)
            throws IOException, InterruptedException {
        if (Files.exists(dir)) {
            throw new IllegalArgumentException("a crash trial needs a new directory: " + dir);
        }
        Files.createDirectories(dir);
        String java = ProcessHandle.current().info().command().orElse("java");
        Process child = new ProcessBuilder(java, "-cp", classPath(), CrashRecovery.class.getName(),
                store.name(), dir.toString(), String.valueOf(snapshots), String.valueOf(memtableBytes))
                .redirectErrorStream(true).start();
        StringBuilder said = new StringBuilder();
        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                said.append(line).append('\n');
            }
        }
        if (!child.waitFor(10, TimeUnit.MINUTES)) {
            child.destroyForcibly();
            throw new InterruptedIOException("the writer did not finish in 10 minutes");
        }
        long written = (long) snapshots * BUSES;
        if (child.exitValue() != HALTED || !said.toString().contains("wrote " + written)) {
            throw new IOException("the writer failed (exit " + child.exitValue() + "): " + said.toString().strip());
        }

        long logBytes = logBytes(dir);
        long started = System.nanoTime();
        try (PingStore reopened = open(store, dir, memtableBytes)) {
            double openMillis = (System.nanoTime() - started) / 1e6;
            String report = reopened instanceof SedimentPingStore sediment ? describe(sediment.engine()
                    .recoveryReport()) : "";
            long found = 0;
            long last = START_MILLIS + snapshots * POLL_MILLIS;
            for (int bus = 0; bus < BUSES; bus++) {
                found += reopened.vehicleTrack(FEED, ping(bus, 0).vehicleId(), START_MILLIS, last, snapshots + 1)
                        .size();
            }
            return new Trial(store, memtableBytes, written, logBytes, openMillis, found, report);
        }
    }

    private static String describe(RecoveryReport report) {
        return report.logsReplayed() + " logs, " + report.batchesReplayed() + " batches replayed, "
                + report.bytesDropped() + " bytes dropped";
    }

    /** Bytes in the write-ahead logs, which opening must replay: Sediment's and RocksDB's both end in .log. */
    static long logBytes(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            long total = 0;
            for (Path file : (Iterable<Path>) files::iterator) {
                if (file.getFileName().toString().endsWith(".log")) {
                    total += Files.size(file);
                }
            }
            return total;
        }
    }

    /**
     * The class path this code was loaded from, for the child. Under {@code exec:java} that is the plugin's class
     * loader, not the JVM's class path, so the loader's own URLs are used when it has them.
     */
    static String classPath() {
        if (CrashRecovery.class.getClassLoader() instanceof URLClassLoader loader) {
            List<String> paths = new ArrayList<>();
            for (URL url : loader.getURLs()) {
                try {
                    paths.add(Path.of(url.toURI()).toString());
                } catch (URISyntaxException | IllegalArgumentException e) {
                    throw new IllegalStateException("cannot pass the class path on: " + url, e);
                }
            }
            return String.join(File.pathSeparator, paths);
        }
        return System.getProperty("java.class.path");
    }
}
