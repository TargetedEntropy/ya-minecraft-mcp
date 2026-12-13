package dev.yamc.mcp.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FileSettingsTest {
    /** What was logged: a message, and whether it was a problem. */
    private final Map<String, Boolean> logged = new LinkedHashMap<>();

    private FileSettings load(Path file) {
        return FileSettings.load(file, (message, problem) -> logged.put(message, problem != null));
    }

    @Test
    void newFileHasEveryKeyAndReadsBackAsDefaults(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        load(file); // writes the template
        Properties written = new Properties();
        try (var r = Files.newBufferedReader(file)) {
            written.load(r);
        }
        // The keys released so far: existing files must keep working.
        assertEquals(java.util.Set.of("port", "bindAddress", "requireToken", "clientThreadTimeoutMs", "enableActions",
                "enableIntegratedServerTools", "enableLocate", "toolGroups", "rememberContainers", "rememberTrades", "freecamMaxDistance", "freecamOnMultiplayer", "tasksOnMultiplayer", "attackPlayers", "eventBufferSize", "logBufferSize",
                "push.enabled", "push.eventTypes"), written.stringPropertyNames());
        FileSettings read = load(file);
        for (Setting<?> s : Settings.ALL) assertEquals(s.def(), read.get(s), s.key());
    }

    /** Loads a file with this text, and returns what was added to it. Also checks that it is only added once. */
    private String added(Path dir, String text) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        Files.writeString(file, text);
        FileSettings first = load(file);
        String now = Files.readString(file);
        assertTrue(now.startsWith(text), now);
        FileSettings second = load(file);
        assertEquals(now, Files.readString(file));
        for (Setting<?> s : Settings.ALL) assertEquals(first.get(s), second.get(s), s.key());
        return now.substring(text.length());
    }

    @Test
    void missingSettingsAreAddedAndTheRestStaysTheSame(@TempDir Path dir) throws Exception {
        String old = "# mine\r\nport = 30000\n\nunknown=kept\n#enableLocate=false\nrequireToken=\npush.enabled:false";
        String added = added(dir, old);
        assertTrue(added.contains("\nrememberContainers=true\n"), added);
        assertTrue(added.contains("\ntasksOnMultiplayer=false\n"), added);
        assertTrue(added.contains("\nenableLocate=true\n"), added); // only a comment in the file
        assertEquals(List.of(false), List.copyOf(logged.values())); // logged once, and not a problem
        for (String key : List.of("port", "requireToken", "push.enabled")) assertFalse(added.contains("\n" + key + "="), key);
        FileSettings s = load(dir.resolve("yamcmcp.properties"));
        assertEquals(30000, s.get(Settings.PORT));
        assertEquals(false, s.get(Settings.PUSH_ENABLED));
        Properties all = new Properties();
        try (var r = Files.newBufferedReader(dir.resolve("yamcmcp.properties"))) {
            all.load(r);
        }
        assertEquals("kept", all.getProperty("unknown"));
        for (Setting<?> setting : Settings.ALL) assertTrue(all.containsKey(setting.propertiesKey()), setting.key());
    }

    @Test
    void theLastLineIsNotJoinedToWhatIsAdded(@TempDir Path dir) throws Exception {
        for (String end : List.of("", "\n", "\r\n", "\\", "\\\n", "\\\r\n")) {
            String added = added(dir, "port=30000\npush.eventTypes=death" + end);
            assertTrue(added.contains("\nbindAddress=127.0.0.1\n"), end);
            FileSettings s = load(dir.resolve("yamcmcp.properties"));
            assertEquals(List.of("death"), s.get(Settings.PUSH_EVENT_TYPES), end);
            assertEquals("127.0.0.1", s.get(Settings.BIND_ADDRESS), end);
        }
    }

    @Test
    void aCompleteFileIsNotChanged(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        load(file); // writes the template
        assertEquals("", added(dir, Files.readString(file)));
    }

    @Test
    void anUnreadableFileIsNotChanged(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        byte[] notUtf8 = {'p', 'o', 'r', 't', '=', (byte) 0xff, '\n'};
        Files.write(file, notUtf8);
        assertEquals(25599, load(file).get(Settings.PORT));
        assertArrayEquals(notUtf8, Files.readAllBytes(file));
        assertEquals(List.of(true), List.copyOf(logged.values()));
    }

    @Test
    void aReadOnlyFileStillWorks(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        Files.writeString(file, "port=30000\n");
        assumeTrue(file.toFile().setWritable(false) && !Files.isWritable(file)); // root can write to it anyway
        FileSettings s = load(file);
        assertEquals(30000, s.get(Settings.PORT));
        assertEquals(false, s.get(Settings.TASKS_ON_MULTIPLAYER));
        assertEquals("port=30000\n", Files.readString(file));
        assertEquals(List.of(true), List.copyOf(logged.values()));
    }

    @Test
    void linksAndPermissionsAreKept(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("real.properties"), link = dir.resolve("yamcmcp.properties");
        Files.writeString(target, "port=30000\n");
        assumeTrue(Files.getFileStore(target).supportsFileAttributeView("posix"));
        var permissions = PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(target, permissions);
        Files.createSymbolicLink(link, target);
        load(link);
        assertTrue(Files.isSymbolicLink(link));
        assertTrue(Files.readString(target).contains("tasksOnMultiplayer=false"));
        assertEquals(permissions, Files.getPosixFilePermissions(target));
    }

    @Test
    void invalidValuesFallBackToDefaults(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("yamcmcp.properties");
        Files.writeString(file, "port=80\nrequireToken=\neventBufferSize=lots\npush.eventTypes= death, ,damage \n");
        FileSettings s = load(file);
        assertEquals(25599, s.get(Settings.PORT));
        assertEquals(true, s.get(Settings.REQUIRE_TOKEN));
        assertEquals(1000, s.get(Settings.EVENT_BUFFER_SIZE));
        assertEquals(List.of("death", "damage"), s.get(Settings.PUSH_EVENT_TYPES));
        assertEquals("127.0.0.1", s.get(Settings.BIND_ADDRESS));
    }
}
