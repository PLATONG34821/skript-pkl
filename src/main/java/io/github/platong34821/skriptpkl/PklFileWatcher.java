package io.github.platong34821.skriptpkl;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Watches .pkl files on disk and triggers debounced hot-reloads in {@link PklManager}.
 * Uses native {@link WatchService} on Linux/Windows and fast mtime/size polling on macOS
 * (where JDK's WatchService defaults to a 10-second polling loop).
 */
public final class PklFileWatcher implements Closeable {

    /**
     * How often the files are compared with what was last evaluated where native watching is used.
     * That finds changes the system did not report, such as those in a folder that was deleted and created again.
     */
    private static final long BACKUP_CHECK_MS = 5_000L;

    private static final class WatchedTarget {
        final String id;
        final Path file;
        volatile FileState seen;
        volatile boolean reportedEmpty;

        WatchedTarget(String id, PklManager.WatchableFile file) {
            this.id = id;
            this.file = file.path();
            this.seen = file.lastEvaluated();
        }
    }

    private final PklManager manager;
    private final Logger logger;
    private final Executor mainThread;
    private final boolean useFastPolling;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final Map<String, WatchedTarget> watchedById = new ConcurrentHashMap<>();
    private final Map<Path, WatchKey> dirWatchKeys = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingReloads = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler;
    private final WatchService watchService;
    private final Thread watcherThread;

    public PklFileWatcher(PklManager manager, Logger logger) {
        this(manager, logger, Runnable::run);
    }

    /** @param mainThread runs the code that hands the result of a reload over to scripts */
    public PklFileWatcher(PklManager manager, Logger logger, Executor mainThread) {
        this.manager = manager;
        this.logger = logger;
        this.mainThread = mainThread;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        this.useFastPolling = os.contains("mac");

        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "skript-pkl-watcher-debounce");
            t.setDaemon(true);
            return t;
        });

        WatchService ws = null;
        Thread wt = null;
        if (!useFastPolling) {
            try {
                ws = FileSystems.getDefault().newWatchService();
                WatchService activeWs = ws;
                wt = new Thread(() -> runWatchLoop(activeWs), "skript-pkl-watcher");
                wt.setDaemon(true);
                wt.start();
            } catch (IOException e) {
                if (logger != null) {
                    logger.warning("Native WatchService unavailable, falling back to polling: " + e.getMessage());
                }
            }
        }
        this.watchService = ws;
        this.watcherThread = wt;

        long pollMs = watchService != null ? BACKUP_CHECK_MS : Math.max(150L, manager.getConfig().watchDebounceMs());
        this.scheduler.scheduleWithFixedDelay(this::checkWatchedFiles, pollMs, pollMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Watches the file {@code id} was last loaded from. That load may have failed, or the file may not exist yet:
     * the id is then loaded as soon as the file is in order.
     */
    public synchronized boolean watch(String id) {
        if (closed.get() || id == null || id.isBlank()) {
            return false;
        }
        String key = id.trim();
        PklManager.WatchableFile file = manager.getWatchableFile(key);
        if (file == null || file.path().getParent() == null) {
            return false;
        }
        WatchedTarget current = watchedById.get(key);
        if (current != null && current.file.equals(file.path())) {
            current.seen = file.lastEvaluated();
            return true;
        }
        unwatch(key);
        watchedById.put(key, new WatchedTarget(key, file));
        try {
            watchFolder(file.path().getParent());
        } catch (IOException e) {
            if (logger != null) {
                logger.warning("Failed to watch directory " + file.path().getParent() + ", checking it every "
                        + BACKUP_CHECK_MS / 1000 + " seconds instead: " + e.getMessage());
            }
        }
        return true;
    }

    /** Keeps up with a watched id that has just been loaded or reloaded, possibly from another file than before. */
    public synchronized void onEvaluated(String id) {
        if (isWatching(id) && !watch(id)) { // it is inline text now
            unwatch(id);
        }
    }

    public synchronized boolean unwatch(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        String key = id.trim();
        WatchedTarget removed = watchedById.remove(key);
        ScheduledFuture<?> pending = pendingReloads.remove(key);
        if (pending != null) {
            pending.cancel(false);
        }
        if (removed != null && watchService != null) {
            Path parent = removed.file.getParent();
            boolean stillNeeded = watchedById.values().stream()
                    .anyMatch(t -> parent.equals(t.file.getParent()));
            if (!stillNeeded) {
                WatchKey wk = dirWatchKeys.remove(parent);
                if (wk != null) {
                    wk.cancel();
                }
            }
        }
        return removed != null;
    }

    public void unwatchAll() {
        for (String id : Set.copyOf(watchedById.keySet())) {
            unwatch(id);
        }
    }

    public boolean isWatching(String id) {
        return id != null && watchedById.containsKey(id.trim());
    }

    public Set<String> getWatchedIds() {
        return Collections.unmodifiableSet(watchedById.keySet());
    }

    /** Asks the system for changes in a folder. Asking again only matters if the folder has been replaced. */
    private void watchFolder(Path folder) throws IOException {
        if (watchService == null || !Files.isDirectory(folder)) {
            return;
        }
        WatchKey key = folder.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY
        );
        WatchKey previous = dirWatchKeys.put(folder, key);
        if (previous != null && previous != key) {
            previous.cancel();
        }
    }

    private void checkWatchedFiles() {
        for (Path folder : watchedById.values().stream().map(t -> t.file.getParent()).distinct().toList()) {
            try {
                watchFolder(folder);
            } catch (IOException ignored) {
                // The comparison below works without it.
            }
        }
        for (WatchedTarget target : watchedById.values()) {
            FileState now = FileState.of(target.file);
            if (now != null && !now.equals(target.seen)) {
                target.seen = now;
                scheduleReload(target);
            }
        }
    }

    private void runWatchLoop(WatchService ws) {
        while (!closed.get()) {
            WatchKey key;
            try {
                key = ws.take();
            } catch (InterruptedException | java.nio.file.ClosedWatchServiceException e) {
                break;
            }
            Path dir = (Path) key.watchable();
            for (WatchEvent<?> event : key.pollEvents()) {
                if (!(event.context() instanceof Path relName)) { // OVERFLOW: the next check finds what was missed
                    continue;
                }
                Path changedFile = dir.resolve(relName).toAbsolutePath().normalize();
                for (WatchedTarget target : watchedById.values()) {
                    if (target.file.equals(changedFile)) {
                        scheduleReload(target);
                    }
                }
            }
            if (!key.reset()) {
                dirWatchKeys.remove(dir, key);
            }
        }
    }

    private void scheduleReload(WatchedTarget target) {
        if (closed.get()) {
            return;
        }
        ScheduledFuture<?> next = scheduler.schedule(
                () -> reload(target), manager.getConfig().watchDebounceMs(), TimeUnit.MILLISECONDS);
        ScheduledFuture<?> previous = pendingReloads.put(target.id, next);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    private void reload(WatchedTarget target) {
        String id = target.id;
        if (closed.get() || watchedById.get(id) != target) {
            return;
        }
        if (manager.getWatchableFile(id) == null) { // unloaded in the meantime
            unwatch(id);
            return;
        }
        // Read before evaluating, so that a save during the evaluation counts as the next change.
        target.seen = FileState.of(target.file);
        if (target.seen == null) {
            return;
        }
        if (target.seen.size() == 0) { // an upload has emptied the file and not filled it again yet
            if (!target.reportedEmpty && logger != null) {
                logger.info("Watched Pkl '" + id + "' is empty right now. Keeping its last values until the file has content.");
            }
            target.reportedEmpty = true;
            return;
        }
        target.reportedEmpty = false;

        String error = manager.runDetached(() -> manager.reloadWatched(id, target.file));
        mainThread.execute(() -> manager.setLastError(error));
        if (error == null && manager.isLoaded(id) && logger != null) {
            logger.info("Auto-reloaded watched Pkl '" + id + "'.");
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        for (ScheduledFuture<?> future : pendingReloads.values()) {
            future.cancel(false);
        }
        pendingReloads.clear();
        watchedById.clear();
        for (WatchKey wk : dirWatchKeys.values()) {
            wk.cancel();
        }
        dirWatchKeys.clear();
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {}
        }
        if (watcherThread != null) {
            watcherThread.interrupt();
        }
        scheduler.shutdownNow();
    }
}
