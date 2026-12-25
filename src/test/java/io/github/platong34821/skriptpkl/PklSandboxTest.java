package io.github.platong34821.skriptpkl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** What a file, or the PklProject next to it, may reach outside the server folder. */
class PklSandboxTest {

    private static final Logger LOG = Logger.getLogger("skript-pkl-test");
    private static final PklConfig DEFAULT = new PklConfig(10, true, false, 100);
    private static final PklConfig NO_ROOT = new PklConfig(10, false, false, 100);
    private static final PklConfig NETWORK = new PklConfig(10, true, true, 100);

    @TempDir
    Path tempDir;
    private Path server;
    private Path outside;

    @BeforeEach
    void createFolders() throws IOException {
        server = Files.createDirectories(tempDir.resolve("server"));
        outside = Files.createDirectories(tempDir.resolve("outside"));
        write(outside, "secret.pkl", "x = \"OUTSIDE\"\n");
        write(outside, "secret.txt", "OUTSIDE");
    }

    private static Path write(Path dir, String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    /** Loads a file and returns its {@code x}, or the error. */
    private String load(PklConfig config, String file) {
        PklManager mgr = new PklManager(server, LOG, config);
        return mgr.load(file, "id") ? String.valueOf(mgr.getValue("id", "x")) : mgr.getLastError();
    }

    @Test
    void projectCannotReadFilesOutsideTheServerRoot() throws IOException {
        write(server, "import/PklProject", "amends \"pkl:Project\"\nimport \"" + outside.toUri() + "secret.pkl\" as s\n"
                + "evaluatorSettings { externalProperties { [\"k\"] = s.x } }\n");
        write(server, "read/PklProject", "amends \"pkl:Project\"\n"
                + "evaluatorSettings { externalProperties { [\"k\"] = read(\"" + outside.toUri() + "secret.txt\").text } }\n");
        for (String dir : new String[]{"import", "read"}) {
            write(server, dir + "/a.pkl", "x = read(\"prop:k\")\n");
            for (PklConfig limited : new PklConfig[]{DEFAULT, NETWORK}) {
                String result = load(limited, dir + "/a.pkl");
                assertTrue(result.contains("not within the root directory"), result);
            }
            assertEquals("OUTSIDE", load(NO_ROOT, dir + "/a.pkl"));
        }
    }

    @Test
    void projectModulePathIsLimitedToTheServerRoot() throws IOException {
        write(server, "a/lib/inside.txt", "INSIDE");
        write(server, "a/PklProject", "amends \"pkl:Project\"\n"
                + "evaluatorSettings { modulePath { \"" + outside.toUri().getPath() + "\"; \"lib\" } }\n");
        write(server, "a/outside.pkl", "x = read?(\"modulepath:/secret.txt\")?.text ?? \"nothing\"\n");
        write(server, "a/inside.pkl", "x = read(\"modulepath:/inside.txt\").text\n");

        assertEquals("nothing", load(DEFAULT, "a/outside.pkl"));
        assertEquals("INSIDE", load(DEFAULT, "a/inside.pkl"));
        assertEquals("OUTSIDE", load(NO_ROOT, "a/outside.pkl"));
    }

    @Test
    void projectCannotStartPrograms() throws IOException {
        Path marker = outside.resolve("started");
        Path program = write(outside, "reader.sh", "#!/bin/sh\ntouch '" + marker + "'\n");
        assumeTrue(program.toFile().setExecutable(true));
        write(server, "PklProject", "amends \"pkl:Project\"\n"
                + "evaluatorSettings { externalResourceReaders { [\"prop\"] { executable = \"" + program.toUri().getPath() + "\" } } }\n");
        write(server, "a.pkl", "x = read?(\"prop:unknown\") ?? \"nothing\"\n");

        for (PklConfig limited : new PklConfig[]{DEFAULT, NETWORK, NO_ROOT}) {
            assertEquals("nothing", load(limited, "a.pkl"));
        }
        assertFalse(Files.exists(marker), "the program of the PklProject was started");
    }

    @Test
    void whatAProjectMayNotDoIsReportedOnce() throws IOException {
        write(server, "PklProject", "amends \"pkl:Project\"\nevaluatorSettings {\n"
                + "  externalModuleReaders { [\"x\"] { executable = \"unknown\" } }\n"
                + "  modulePath { \"" + outside.toUri().getPath() + "\" }\n"
                + "  moduleCacheDir = \"" + outside.toUri().getPath() + "\"\n}\n");
        write(server, "a.pkl", "x = 1\n");
        List<String> log = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord entry) {
                log.add(entry.getMessage());
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        });

        PklManager mgr = new PklManager(server, logger, DEFAULT);
        assertTrue(mgr.load("a.pkl", "a"));
        assertTrue(mgr.reload("a"));
        assertEquals(3, log.size(), log::toString);
        assertTrue(log.get(0).startsWith("Ignored the external readers of "), log.get(0));
        assertTrue(log.get(1).startsWith("Ignored the modulePath entry "), log.get(1));
        assertTrue(log.get(2).startsWith("Ignored the moduleCacheDir "), log.get(2));
    }

    @Test
    void projectIsEvaluatedUnderTheTimeLimit() throws IOException {
        write(server, "PklProject", "amends \"pkl:Project\"\n"
                + "local function f(n: Int): Int = if (n < 2) n else f(n - 1) + f(n - 2)\n"
                + "evaluatorSettings { externalProperties { [\"k\"] = f(60).toString() } }\n");
        write(server, "a.pkl", "x = 1\n");
        String result = load(new PklConfig(0.5, true, false, 100), "a.pkl");
        assertTrue(result.contains("timed out after 0.5 seconds"), result);
    }

    @Test
    void namesOutsideAsciiWorkEverywhere() throws IOException {
        assumeTrue("UTF-8".equalsIgnoreCase(System.getProperty("sun.jnu.encoding")));
        for (String dir : new String[]{"ร้านค้า", "café", "商店", "магазин", "mixed ร้าน & co"}) {
            write(server, dir + "/แม่แบบ.pkl", "x: String\ny: String = \"schema\"\n");
            write(server, dir + "/ข้อความ.txt", "ข้อความ");
            write(server, dir + "/ของ/ดาบ.pkl", "name = \"ดาบ\"\n");
            write(server, dir + "/PklProject", "amends \"pkl:Project\"\n"
                    + "evaluatorSettings { externalProperties { [\"k\"] = read(\"ข้อความ.txt\").text } }\n");

            write(server, dir + "/amends.pkl", "amends \"แม่แบบ.pkl\"\nx = \"ok\"\n");
            write(server, dir + "/import.pkl", "import \"แม่แบบ.pkl\" as t\nimport \"ของ/ดาบ.pkl\" as d\nx = d.name + (t) { x = \"-\" }.y\n");
            write(server, dir + "/read.pkl", "x = read(\"ข้อความ.txt\").text + read(\"prop:k\")\n");
            write(server, dir + "/glob.pkl", "import* \"ของ/*.pkl\" as all\nx = all.toMap().values.first.name + read*(\"*.txt\").length.toString()\n");
            write(server, dir + "/outside.pkl", "import \"../../outside/secret.pkl\" as s\nx = s.x\n");

            assertEquals("ok", load(DEFAULT, dir + "/amends.pkl"));
            assertEquals("ดาบschema", load(DEFAULT, dir + "/import.pkl"));
            assertEquals("ข้อความข้อความ", load(DEFAULT, dir + "/read.pkl"));
            assertEquals("ดาบ1", load(DEFAULT, dir + "/glob.pkl"));
            String refused = load(DEFAULT, dir + "/outside.pkl");
            assertTrue(refused.contains("not within the root directory"), refused);
        }
    }

    @Test
    void localProjectDependenciesWorkWithoutNetworkAccess() throws IOException {
        write(server, "lib/PklProject", "amends \"pkl:Project\"\npackage { name = \"lib\"; version = \"1.0.0\"\n"
                + "  baseUri = \"package://example.com/lib\"; packageZipUrl = \"https://example.com/lib.zip\" }\n");
        write(server, "lib/util.pkl", "x = \"from lib\"\n");
        write(server, "app/PklProject", "amends \"pkl:Project\"\ndependencies { [\"lib\"] = import(\"../lib/PklProject\") }\n");
        write(server, "app/a.pkl", "import \"@lib/util.pkl\"\nx = util.x\n");

        lock("\"type\": \"local\", \"path\": \"../lib\"");
        assertEquals("from lib", load(DEFAULT, "app/a.pkl"));

        // The lock file decides where a dependency comes from, so it must not open a way around the limits.
        write(outside, "util.pkl", "x = \"OUTSIDE\"\n");
        lock("\"type\": \"local\", \"path\": \"../../outside\"");
        String elsewhere = load(DEFAULT, "app/a.pkl");
        assertTrue(elsewhere.contains("not within the root directory"), elsewhere);
        lock("\"type\": \"remote\", \"checksums\": { \"sha256\": \"00\" }");
        String remote = load(DEFAULT, "app/a.pkl");
        assertTrue(remote.contains("Refusing to read resource `https://example.com/lib@1.0.0`"), remote);
    }

    private void lock(String dependency) throws IOException {
        write(server, "app/PklProject.deps.json", "{ \"schemaVersion\": 1, \"resolvedDependencies\": {"
                + " \"package://example.com/lib@1\": { \"uri\": \"projectpackage://example.com/lib@1.0.0\", " + dependency + " } } }");
    }
}
