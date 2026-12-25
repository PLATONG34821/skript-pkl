package io.github.platong34821.skriptpkl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

/** What a file looked like on disk. A different state means that the file was saved again. */
record FileState(FileTime modified, long size) {

    /** Reads the current state, or returns null while there is no such file. */
    static FileState of(Path file) {
        try {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            return attributes.isRegularFile() ? new FileState(attributes.lastModifiedTime(), attributes.size()) : null;
        } catch (IOException e) {
            return null; // missing, or being replaced at this very moment
        }
    }
}
