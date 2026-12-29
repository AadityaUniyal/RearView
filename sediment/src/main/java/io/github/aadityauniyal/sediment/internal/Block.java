package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.Arrays;
import java.util.Comparator;

/** A finished block from {@link BlockBuilder}, read without copying it. */
public final class Block {

    private final byte[] data;
    private final Comparator<byte[]> comparator;
    private final int restartsOffset;
    private final int restartCount;

    public Block(byte[] contents, Comparator<byte[]> comparator) throws CorruptionException {
        if (contents.length < 4) {
            throw new CorruptionException("block of " + contents.length + " bytes is too short");
        }
        int count = new ByteReader(contents, contents.length - 4, 4).readFixed32();
        long trailer = 4L * count + 4;
        if (count < 1 || trailer > contents.length) {
            throw new CorruptionException("block claims " + count + " restart points");
        }
        this.data = contents;
        this.comparator = comparator;
        this.restartCount = count;
        this.restartsOffset = contents.length - (int) trailer;
    }

    public KvIterator iterator() {
        return new BlockIterator();
    }

    /** Bytes of the block's contents. */
    public int size() {
        return data.length;
    }

    private int restartPoint(int index) throws CorruptionException {
        int offset = new ByteReader(data, restartsOffset + 4 * index, 4).readFixed32();
        if (offset < 0 || offset > restartsOffset) {
            throw new CorruptionException("restart point " + index + " points outside the block");
        }
        return offset;
    }

    private final class BlockIterator implements KvIterator {
        /** Offset of the entry after the current one; equal to restartsOffset at the end. */
        private int nextOffset = restartsOffset;
        private byte[] key = new byte[0];
        private byte[] value;
        private boolean valid;

        @Override
        public boolean valid() {
            return valid;
        }

        @Override
        public void seekToFirst() throws CorruptionException {
            moveToRestart(0);
            parseNext();
        }

        @Override
        public void seek(byte[] target) throws CorruptionException {
            // Find the last restart point whose key is before the target, then scan forward from it.
            int low = 0;
            int high = restartCount - 1;
            while (low < high) {
                int mid = (low + high + 1) >>> 1;
                if (comparator.compare(keyAtRestart(mid), target) < 0) {
                    low = mid;
                } else {
                    high = mid - 1;
                }
            }
            moveToRestart(low);
            parseNext();
            while (valid && comparator.compare(key, target) < 0) {
                parseNext();
            }
        }

        @Override
        public void next() throws CorruptionException {
            if (!valid) {
                throw new IllegalStateException("iterator is not at an entry");
            }
            parseNext();
        }

        @Override
        public byte[] key() {
            return key;
        }

        @Override
        public byte[] value() {
            return value;
        }

        private void moveToRestart(int index) throws CorruptionException {
            nextOffset = restartPoint(index);
            key = new byte[0];
            valid = false;
        }

        private byte[] keyAtRestart(int index) throws CorruptionException {
            int offset = restartPoint(index);
            ByteReader reader = new ByteReader(data, offset, restartsOffset - offset);
            if (reader.readVarint32() != 0) {
                throw new CorruptionException("restart point " + index + " does not hold a full key");
            }
            int keyLength = reader.readVarint32();
            reader.readVarint32();
            return reader.readBytes(keyLength);
        }

        private void parseNext() throws CorruptionException {
            if (nextOffset >= restartsOffset) {
                valid = false;
                return;
            }
            ByteReader reader = new ByteReader(data, nextOffset, restartsOffset - nextOffset);
            int shared = reader.readVarint32();
            int unshared = reader.readVarint32();
            int valueLength = reader.readVarint32();
            if (shared > key.length) {
                throw new CorruptionException("entry shares " + shared + " bytes with a " + key.length
                        + "-byte key");
            }
            byte[] suffix = reader.readBytes(unshared);
            byte[] next = Arrays.copyOf(key, shared + unshared);
            System.arraycopy(suffix, 0, next, shared, unshared);
            key = next;
            value = reader.readBytes(valueLength);
            nextOffset = reader.position();
            valid = true;
        }
    }
}
