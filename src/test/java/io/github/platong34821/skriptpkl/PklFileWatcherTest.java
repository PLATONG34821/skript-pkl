package io.github.platong34821.skriptpkl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class PklFileWatcherTest {

    private static final Logger LOG = Logger.getLogger("skript-pkl-test");
    private static final long SETTLE_MS = 700; // longer than one check plus the debounce delay

    @TempDir
    Path dir;
    private final List<String> events = new CopyOnWriteArrayList<>();
    private PklManager mgr;
    private PklFileWatcher watcher;

    @BeforeEach
    void start() {
        mgr = new PklManager(dir, LOG, new PklConfig(10, true, false, 100));
        watcher = new PklFileWatcher(mgr, LOG);
        mgr.setListener(new PklManager.PklListener() {
            @Override
            public void onLoad(PklManager.LoadedPkl entry) {
                watcher.onEvaluated(entry.id());
                events.add("load:" + entry.id());
            }

            @Override
            public void onReload(PklManager.LoadedPkl entry, boolean fromWatcher) {
                watcher.onEvaluated(entry.id());
                events.add("reload:" + entry.id() + ":" + fromWatcher);
            }

            @Override
            public void onError(String id, String error) {
                events.add("error:" + id);
            }
        });
    }

    @AfterEach
    void stop() {
        watcher.close();
    }

    private Path write(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }

    private static void await(BooleanSupplier condition, Supplier<String> problem) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, problem);
            Thread.sleep(20);
        }
    }

    private void awaitValue(String id, Object expected) throws InterruptedException {
        await(() -> expected.equals(mgr.getValue(id, "v")),
                () -> "Still " + mgr.getValue(id, "v") + " instead of " + expected);
    }

    /** The event follows the new value, so a test that looks at the events has to wait for it on its own. */
    private void awaitEvent(String event) throws InterruptedException {
        await(() -> events.contains(event), () -> event + " is missing in " + events);
    }

    @Test
    void followsAnIdToTheFileItWasLastLoadedFrom() throws Exception {
        write("old.pkl", "v = 1\n");
        write("new.pkl", "v = 2\n");
        assertTrue(mgr.load("old.pkl", "shop"));
        assertTrue(watcher.watch("shop"));
        assertTrue(mgr.load("new.pkl", "shop"));

        write("new.pkl", "v = 30\n");
        awaitValue("shop", 30L);
        awaitEvent("reload:shop:true");

        events.clear();
        write("old.pkl", "v = 400\n");
        Thread.sleep(SETTLE_MS);
        assertEquals(List.of(), events);

        assertTrue(mgr.loadText("v = 5", "shop", null, null));
        assertFalse(watcher.isWatching("shop"));
    }

    @Test
    void loadsAFileOnceItIsFixed() throws Exception {
        write("broken.pkl", "v = \n");
        assertFalse(mgr.load("broken.pkl", "broken", java.util.Map.of("k", "prop")));
        assertFalse(mgr.load("later/missing.pkl", "missing"));
        String error = mgr.getLastError();
        assertTrue(watcher.watch("broken"));
        assertTrue(watcher.watch("missing"));
        assertFalse(watcher.watch("unknown"));
        assertEquals(error, mgr.getLastError());

        write("broken.pkl", "v = read(\"prop:k\")\n");
        awaitValue("broken", "prop");
        awaitEvent("reload:broken:true");

        Files.createDirectories(dir.resolve("later"));
        write("later/missing.pkl", "v = 1\n");
        awaitValue("missing", 1L);
    }

    @Test
    void forgetsAFailedLoadOnUnload() throws Exception {
        write("broken.pkl", "v = \n");
        assertFalse(mgr.load("broken.pkl", "broken"));
        mgr.unload("broken");
        assertFalse(watcher.watch("broken"));
    }

    @Test
    void findsAFileInAFolderThatWasDeletedAndCreatedAgain() throws Exception {
        Files.createDirectories(dir.resolve("sub"));
        write("sub/shop.pkl", "v = 1\n");
        assertTrue(mgr.load("sub/shop.pkl", "shop"));
        assertTrue(watcher.watch("shop"));

        Files.delete(dir.resolve("sub/shop.pkl"));
        Files.delete(dir.resolve("sub"));
        Thread.sleep(SETTLE_MS);
        assertEquals(1L, mgr.getValue("shop", "v"));
        Files.createDirectories(dir.resolve("sub"));
        Thread.sleep(SETTLE_MS);
        write("sub/shop.pkl", "v = 20\n");
        awaitValue("shop", 20L);
        write("sub/shop.pkl", "v = 300\n");
        awaitValue("shop", 300L);
    }

    @Test
    void keepsTheValuesWhileAnUploadHasEmptiedTheFile() throws Exception {
        write("shop.pkl", "v = 1\n");
        assertTrue(mgr.load("shop.pkl", "shop"));
        assertTrue(watcher.watch("shop"));
        events.clear();

        write("shop.pkl", "");
        Thread.sleep(SETTLE_MS);
        assertEquals(1L, mgr.getValue("shop", "v"));
        assertEquals(List.of(), events);

        write("shop.pkl", "v = 2\n");
        awaitValue("shop", 2L);

        // An explicit reload still takes the empty file at its word.
        watcher.unwatch("shop");
        write("shop.pkl", "");
        assertTrue(mgr.reload("shop"));
        assertTrue(mgr.isEmpty("shop", null));
    }

    @Test
    void noticesASaveDuringTheEvaluation() throws Exception {
        write("shop.pkl", "v = 1\n");
        assertTrue(mgr.load("shop.pkl", "shop"));
        assertTrue(watcher.watch("shop"));

        mgr.setConfig(PklManagerTest.GATE_CONFIG);
        Path gate = PklManagerTest.createGate(dir);
        write("shop.pkl", PklManagerTest.WAITS_FOR_GATE);
        try (OutputStream out = Files.newOutputStream(gate)) { // opens once the evaluation is waiting
            out.write("v = \"old\"\n".getBytes(StandardCharsets.UTF_8));
            write("shop.pkl", "v = \"saved meanwhile\"\n");
        }
        awaitValue("shop", "saved meanwhile");
    }

    @Test
    void anUnloadDuringTheReloadIsFinal() throws Exception {
        write("shop.pkl", "v = 1\n");
        assertTrue(mgr.load("shop.pkl", "shop"));
        assertTrue(watcher.watch("shop"));
        events.clear();

        mgr.setConfig(PklManagerTest.GATE_CONFIG);
        Path gate = PklManagerTest.createGate(dir);
        write("shop.pkl", PklManagerTest.WAITS_FOR_GATE);
        try (OutputStream out = Files.newOutputStream(gate)) {
            out.write("v = 2\n".getBytes(StandardCharsets.UTF_8));
            watcher.unwatch("shop");
            assertTrue(mgr.unload("shop"));
        }
        Thread.sleep(SETTLE_MS);
        assertFalse(mgr.isLoaded("shop"));
        assertEquals(List.of(), events);
    }

    @Test
    void keepsReportingWithoutTouchingTheLastErrorOfScripts() throws Exception {
        List<Runnable> mainThread = new CopyOnWriteArrayList<>();
        try (PklFileWatcher own = new PklFileWatcher(mgr, LOG, mainThread::add)) {
            write("shop.pkl", "v = 1\n");
            assertTrue(mgr.load("shop.pkl", "shop"));
            assertTrue(own.watch("shop"));
            write("shop.pkl", "v = broken\n");
            await(() -> !mainThread.isEmpty(), () -> "No reload happened");
            assertTrue(events.contains("error:shop"));
            assertNull(mgr.getLastError());
            mainThread.forEach(Runnable::run);
            assertTrue(mgr.getLastError().contains("shop"));
        }
    }
}
