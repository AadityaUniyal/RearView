package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class VersionSetTest {

    @Test
    void editRoundTripsEveryField() throws CorruptionException {
        VersionEdit edit = new VersionEdit()
                .setLogNumber(7)
                .setNextFileNumber(12)
                .setLastSequence(99)
                .deleteFile(1, 4)
                .addFile(0, file(9, "a", 5, "m", 3))
                .addFile(2, file(10, "n", 2, "z", 1));

        VersionEdit decoded = VersionEdit.decode(edit.encode());
        assertEquals(7, decoded.logNumber());
        assertEquals(12, decoded.nextFileNumber());
        assertEquals(99, decoded.lastSequence());
        assertEquals(1, decoded.deletedFiles().size());
        assertArrayEquals(new long[] {1, 4}, decoded.deletedFiles().get(0));
        assertEquals(2, decoded.newFiles().size());
        assertEquals(2, decoded.newFiles().get(1).level());
        assertEquals(10, decoded.newFiles().get(1).file().number());
        assertArrayEquals(file(10, "n", 2, "z", 1).largest(), decoded.newFiles().get(1).file().largest());
    }

    @Test
    void damagedEditsAreCorruption() {
        assertThrows(CorruptionException.class, () -> VersionEdit.decode(new byte[] {99}));
        byte[] badLevel = new ByteWriter().writeVarint32(5).writeVarint32(Version.LEVELS).writeVarint64(1)
                .toByteArray();
        assertThrows(CorruptionException.class, () -> VersionEdit.decode(badLevel));
        byte[] good = new VersionEdit().addFile(0, file(1, "a", 1, "b", 1)).encode();
        for (int cut = 1; cut < good.length; cut++) {
            byte[] truncated = java.util.Arrays.copyOf(good, cut);
            assertThrows(CorruptionException.class, () -> VersionEdit.decode(truncated), "cut at " + cut);
        }
    }

    @Test
    void versionsOrderLevelZeroByAgeAndDeeperLevelsByKey() throws CorruptionException {
        Version version = Version.EMPTY.apply(new VersionEdit()
                .addFile(0, file(8, "a", 1, "z", 1))
                .addFile(0, file(3, "b", 1, "c", 1))
                .addFile(1, file(5, "m", 1, "p", 1))
                .addFile(1, file(4, "a", 1, "f", 1)));
        assertEquals(List.of(3L, 8L), numbers(version.files(0)));
        assertEquals(List.of(4L, 5L), numbers(version.files(1)));
        assertEquals(4, version.fileCount());

        Version after = version.apply(new VersionEdit().deleteFile(0, 3));
        assertEquals(List.of(8L), numbers(after.files(0)));
        assertEquals(2, numbers(version.files(0)).size(), "the old version is unchanged");

        assertThrows(CorruptionException.class, () -> after.apply(new VersionEdit().deleteFile(0, 3)));
    }

    @Test
    void recoversWhatWasLoggedAcrossReopens() throws IOException {
        SimStorage storage = new SimStorage(1);
        VersionSet set = VersionSet.empty(storage);
        set.writeSnapshot();
        long tableNumber = set.newFileNumber();
        set.logAndApply(new VersionEdit().addFile(0, file(tableNumber, "a", 2, "k", 1)).setLogNumber(5)
                .setLastSequence(40));
        set.logAndApply(new VersionEdit().addFile(1, file(set.newFileNumber(), "m", 9, "q", 8)));
        long next = set.nextFileNumber();
        set.close();

        VersionSet recovered = VersionSet.recover(storage);
        assertEquals(5, recovered.logNumber());
        assertEquals(40, recovered.lastSequence());
        assertTrue(recovered.nextFileNumber() >= next, "file numbers are never reused");
        assertEquals(List.of(tableNumber), numbers(recovered.current().files(0)));
        assertEquals(1, recovered.current().files(1).size());
        assertEquals(0, recovered.manifestBytesDropped());
    }

    @Test
    void eachSnapshotStartsANewManifestAndRemovesTheOld() throws IOException {
        SimStorage storage = new SimStorage(1);
        VersionSet set = VersionSet.empty(storage);
        set.writeSnapshot();
        set.logAndApply(new VersionEdit().addFile(0, file(set.newFileNumber(), "a", 1, "b", 1)));
        long first = set.manifestNumber();

        set.writeSnapshot();
        assertTrue(set.manifestNumber() > first);
        assertFalse(storage.exists(FileNames.manifest(first)));
        set.close();

        assertEquals(1, VersionSet.recover(storage).current().fileCount());
    }

    @Test
    void aCrashMidSwitchLeavesCurrentNamingACompleteManifest() throws IOException {
        for (long seed = 0; seed < 100; seed++) {
            SimStorage storage = new SimStorage(seed);
            VersionSet set = VersionSet.empty(storage);
            set.writeSnapshot();
            set.logAndApply(new VersionEdit().addFile(0, file(set.newFileNumber(), "a", 1, "b", 1)));

            // Start a switch by hand and crash before the rename is made durable.
            try (WritableFile temp = storage.create(FileNames.CURRENT_TEMP)) {
                temp.append("MANIFEST-999999\n".getBytes(StandardCharsets.UTF_8));
            }
            storage.rename(FileNames.CURRENT_TEMP, FileNames.CURRENT);
            storage.crash();

            VersionSet recovered = VersionSet.recover(storage);
            assertEquals(1, recovered.current().fileCount(), "seed " + seed);
        }
    }

    @Test
    void aTornFinalEditIsIgnored() throws IOException {
        SimStorage storage = new SimStorage(4);
        VersionSet set = VersionSet.empty(storage);
        set.writeSnapshot();
        set.logAndApply(new VersionEdit().addFile(0, file(set.newFileNumber(), "a", 1, "b", 1)));
        String name = FileNames.manifest(set.manifestNumber());
        set.close();

        // Leave the first 7 bytes of another record at the end, as a crash during an append would.
        byte[] contents;
        try (var file = storage.open(name)) {
            contents = file.read(0, (int) file.size());
        }
        try (WritableFile file = storage.create(name)) {
            file.append(contents);
            file.append(new byte[] {1, 2, 3, 4, 0, 0, 0});
            file.sync();
        }
        storage.syncDirectory();

        VersionSet recovered = VersionSet.recover(storage);
        assertEquals(1, recovered.current().fileCount());
        assertEquals(7, recovered.manifestBytesDropped());
    }

    @Test
    void badCurrentFilesAreCorruption() throws IOException {
        for (String contents : new String[] {"MANIFEST-000001", "garbage\n", "MANIFEST-000077\n"}) {
            SimStorage storage = new SimStorage(1);
            try (WritableFile file = storage.create(FileNames.CURRENT)) {
                file.append(contents.getBytes(StandardCharsets.UTF_8));
            }
            if (contents.equals("MANIFEST-000001")) {
                storage.create(FileNames.manifest(1)).close();
            }
            assertThrows(CorruptionException.class, () -> VersionSet.recover(storage), contents);
        }
    }

    @Test
    void logAndApplyNeedsAManifest() {
        VersionSet set = VersionSet.empty(new SimStorage(1));
        assertThrows(IllegalStateException.class, () -> set.logAndApply(new VersionEdit()));
    }

    static FileMeta file(long number, String smallest, long smallestSeq, String largest, long largestSeq) {
        return new FileMeta(number, 1000,
                new InternalKey(smallest.getBytes(StandardCharsets.UTF_8), smallestSeq, ValueType.VALUE).encode(),
                new InternalKey(largest.getBytes(StandardCharsets.UTF_8), largestSeq, ValueType.VALUE).encode());
    }

    private static List<Long> numbers(List<FileMeta> files) {
        return files.stream().map(FileMeta::number).collect(java.util.stream.Collectors.toList());
    }

    @Test
    void fileTimesRoundTripAndFilesFromOlderManifestsReadAsUndated() throws CorruptionException {
        FileMeta dated = new FileMeta(7, 100, file(7, "a", 1, "b", 1).smallest(), file(7, "a", 1, "b", 1).largest(),
                1_700_000_000_000L);
        VersionEdit decoded = VersionEdit.decode(new VersionEdit().addFile(2, dated).encode());
        assertEquals(1_700_000_000_000L, decoded.newFiles().get(0).file().createdMillis());

        // The original new-file entry, tag 4, has no time.
        byte[] old = new ByteWriter()
                .writeVarint32(4).writeVarint32(2).writeVarint64(7).writeVarint64(100)
                .writeLengthPrefixed(dated.smallest()).writeLengthPrefixed(dated.largest())
                .toByteArray();
        FileMeta undated = VersionEdit.decode(old).newFiles().get(0).file();
        assertEquals(7, undated.number());
        assertEquals(0, undated.createdMillis());
    }
}
