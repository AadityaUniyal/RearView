package io.github.aadityauniyal.rearview.gtfs;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads one GTFS text file: comma-separated, with a header row, as RFC 4180 describes. Quoted fields may hold
 * commas, doubled quotes and line breaks. A byte order mark before the header is skipped, and lines may end with
 * LF or CRLF. Columns are looked up by header name, so their order and any extra columns do not matter.
 */
final class CsvReader {

    private final String file;
    private final Reader in;
    private final Map<String, Integer> columns = new HashMap<>();
    private int line;
    private int peeked = -2;
    private List<String> row = List.of();

    CsvReader(String file, Reader in) throws IOException {
        this.file = file;
        this.in = in;
        if (peek() == '\uFEFF') {
            read();
        }
        List<String> header = nextRecord();
        if (header == null) {
            throw new GtfsFormatException(file + " is empty");
        }
        for (int i = 0; i < header.size(); i++) {
            columns.putIfAbsent(header.get(i).trim(), i);
        }
    }

    /** Whether the header has this column. */
    boolean has(String name) {
        return columns.containsKey(name);
    }

    /** Fails unless every named column is in the header. */
    void require(String... names) throws GtfsFormatException {
        for (String name : names) {
            if (!columns.containsKey(name)) {
                throw new GtfsFormatException(file + " has no " + name + " column");
            }
        }
    }

    /** Moves to the next row; false at the end of the file. Blank lines are skipped. */
    boolean next() throws IOException {
        while (true) {
            List<String> record = nextRecord();
            if (record == null) {
                return false;
            }
            if (record.size() == 1 && record.get(0).isEmpty()) {
                continue;
            }
            row = record;
            return true;
        }
    }

    /** The named field of the current row, trimmed; empty if the column or the field is missing. */
    String get(String name) {
        Integer index = columns.get(name);
        if (index == null || index >= row.size()) {
            return "";
        }
        return row.get(index).trim();
    }

    /** Where the current row starts, for error messages. */
    String where() {
        return file + " line " + line;
    }

    private List<String> nextRecord() throws IOException {
        if (peek() == -1) {
            return null;
        }
        line++;
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean wasQuoted = false;
        while (true) {
            int c = read();
            if (quoted) {
                if (c == -1) {
                    throw new GtfsFormatException(file + " line " + line + ": unclosed quote");
                }
                if (c == '"') {
                    if (peek() == '"') {
                        read();
                        field.append('"');
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    field.append((char) c);
                }
                continue;
            }
            if (c == '"' && field.length() == 0 && !wasQuoted) {
                quoted = true;
                wasQuoted = true;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
                wasQuoted = false;
            } else if (c == '\n' || c == -1) {
                fields.add(field.toString());
                return fields;
            } else if (c == '\r') {
                if (peek() == '\n') {
                    continue;
                }
                fields.add(field.toString());
                return fields;
            } else {
                field.append((char) c);
            }
        }
    }

    private int peek() throws IOException {
        if (peeked == -2) {
            peeked = in.read();
        }
        return peeked;
    }

    private int read() throws IOException {
        int c = peek();
        peeked = -2;
        return c;
    }
}
