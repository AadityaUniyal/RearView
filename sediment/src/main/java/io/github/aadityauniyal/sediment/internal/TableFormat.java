package io.github.aadityauniyal.sediment.internal;

/**
 * Layout of an SSTable file:
 *
 * <pre>
 * [data block]...[filter block][index block][footer]
 *
 * footer (40 bytes): filter offset u64, filter size u64, index offset u64, index size u64, magic u64
 * </pre>
 *
 * Every block carries a checksum trailer ({@link BlockIO}). Data blocks hold encoded internal keys in order. The
 * index block maps the last key of each data block to that block's handle. The filter block is one Bloom filter
 * over every user key in the table.
 */
public final class TableFormat {

    public static final int FOOTER_SIZE = 40;

    /** "SEDIMENT" in ASCII. */
    public static final long MAGIC = 0x534544494D454E54L;

    private TableFormat() {
    }
}
