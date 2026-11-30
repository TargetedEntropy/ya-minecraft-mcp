package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AtomicFilesTest {
    @Test
    void aFailedWriteLeavesTheOldFileAndNothingElse(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sub/file");
        AtomicFiles.write(file, out -> out.write("old".getBytes()));
        assertThrows(IOException.class, () -> AtomicFiles.write(file, out -> {
            out.write("ne".getBytes());
            throw new IOException("disk full");
        }));
        assertEquals("old", Files.readString(file));
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
    }
}
