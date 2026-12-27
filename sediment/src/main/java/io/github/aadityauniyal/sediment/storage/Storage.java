package io.github.aadityauniyal.sediment.storage;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A flat directory of files: the only way the engine touches persistent storage.
 *
 * <p>Going through this interface lets the same engine code run on real disk ({@link DiskStorage}) and on a
 * simulated disk that can crash on demand ({@link SimStorage}). The durability rules the engine relies on are:
 * <ul>
 *   <li>bytes appended to a file are durable only after {@link WritableFile#sync()} on that file;</li>
 *   <li>creating, renaming or deleting a file is durable only after {@link #syncDirectory()}.</li>
 * </ul>
 */
public interface Storage {

    /** Creates a new empty file, replacing any file with the same name. */
    WritableFile create(String name) throws IOException;

    /** Opens an existing file for reading. Throws {@link java.nio.file.NoSuchFileException} if it is missing. */
    ReadableFile open(String name) throws IOException;

    boolean exists(String name) throws IOException;

    /** Names of all files, in ascending order. */
    List<String> list() throws IOException;

    /** Deletes a file. Throws {@link java.nio.file.NoSuchFileException} if it is missing. */
    void delete(String name) throws IOException;

    /** Renames a file atomically, replacing {@code to} if it exists. */
    void rename(String from, String to) throws IOException;

    /** Makes earlier creates, renames and deletes durable. */
    void syncDirectory() throws IOException;

    /** Makes every byte of an existing file durable, including bytes written by an earlier process. */
    void syncFile(String name) throws IOException;

    /** File names are plain names: letters, digits, dot, dash and underscore, and never "." or "..". */
    Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9._-]+");

    static String checkName(String name) {
        if (name == null || !VALID_NAME.matcher(name).matches() || name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException("invalid file name: " + name);
        }
        return name;
    }
}
