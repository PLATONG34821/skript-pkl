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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Watches loaded .pkl files on disk and triggers debounced hot-reloads in {@link PklManager}.
 * Uses native {@link WatchService} on Linux/Windows and fast mtime/size polling on macOS
 * (where JDK's WatchService defaults to a 10-second polling loop).
 */
public final class PklFileWatcher implements Closeable {

    private static final class WatchedTarget {
        final String id;
        final Path file;
        volatile long lastModifiedNanos;
        volatile long lastSize;

        WatchedTarget(String id, Path file) {
            this.id = id;
            this.file = file;
            refreshFingerprint();
        }

        boolean hasChanged() {
            if (!Files.isRegularFile(file)) {
                return false;
            }
            try {
                long mtime = Files.getLastModifiedTime(file).to(TimeUnit.NANOSECONDS);
                long size = Files.size(file);
                if (mtime != lastModifiedNanos || size != lastSize) {
                    lastModifiedNanos = mtime;
                    lastSize = size;
                    return true;
                }
            } catch (IOException ignored) {
                // File may be mid-write during atomic rename; retry next cycle.
            }
            return false;
        }

        void refreshFingerprint() {
            try {
                if (Files.isRegularFile(file)) {
                    this.lastModifiedNanos = Files.getLastModifiedTime(file).to(TimeUnit.NANOSECONDS);
                    this.lastSize = Files.size(file);
                }
            } catch (IOException ignored) {
                this.lastModifiedNanos = -1L;
                this.lastSize = -1L;
            }
        }
    }

    private final PklManager manager;
    private final Logger logger;
    private final boolean useFastPolling;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final Map<String, WatchedTarget> watchedById = new ConcurrentHashMap<>();
    private final Map<Path, WatchKey> dirWatchKeys = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingReloads = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler;
    private final WatchService watchService;
    private final Thread watcherThread;

    public PklFileWatcher(PklManager manager, Logger logger) {
        this.manager = manager;
        this.logger = logger;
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

        if (this.watchService == null) {
            long pollMs = Math.max(150L, manager.getConfig().watchDebounceMs());
            this.scheduler.scheduleWithFixedDelay(this::pollWatchedFiles, pollMs, pollMs, TimeUnit.MILLISECONDS);
        }
    }

    public boolean watch(String id) {
        if (closed.get() || id == null || id.isBlank()) {
            return false;
        }
        String key = id.trim();
        PklManager.LoadedPkl entry = manager.getLoaded(key);
        if (entry == null || entry.sourcePath() == null) {
            return false;
        }
        Path file = entry.sourcePath().toAbsolutePath().normalize();
        Path parent = file.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            return false;
        }

        if (watchService != null) {
            dirWatchKeys.computeIfAbsent(parent, dir -> {
                try {
                    return dir.register(
                            watchService,
                            StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_MODIFY
                    );
                } catch (IOException e) {
                    if (logger != null) {
                        logger.warning("Failed to watch directory " + dir + ": " + e.getMessage());
                    }
                    return null;
                }
            });
        }

        watchedById.put(key, new WatchedTarget(key, file));
        return true;
    }

    public boolean unwatch(String id) {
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
            boolean stillNeeded = parent != null && watchedById.values().stream()
                    .anyMatch(t -> parent.equals(t.file.getParent()));
            if (!stillNeeded && parent != null) {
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

    private void pollWatchedFiles() {
        if (closed.get() || watchedById.isEmpty()) {
            return;
        }
        for (WatchedTarget target : watchedById.values()) {
            if (target.hasChanged()) {
                scheduleReload(target.id);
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
                if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                    continue;
                }
                Object ctx = event.context();
                if (!(ctx instanceof Path relName)) {
                    continue;
                }
                Path changedFile = dir.resolve(relName).toAbsolutePath().normalize();
                for (WatchedTarget target : watchedById.values()) {
                    if (target.file.equals(changedFile)) {
                        scheduleReload(target.id);
                    }
                }
            }
            if (!key.reset()) {
                dirWatchKeys.remove(dir);
            }
        }
    }

    private void scheduleReload(String id) {
        if (closed.get()) {
            return;
        }
        long debounceMs = manager.getConfig().watchDebounceMs();
        ScheduledFuture<?> prev = pendingReloads.get(id);
        if (prev != null) {
            prev.cancel(false);
        }
        ScheduledFuture<?> next = scheduler.schedule(() -> {
            pendingReloads.remove(id);
            if (closed.get() || !watchedById.containsKey(id)) {
                return;
            }
            if (!manager.isLoaded(id)) {
                unwatch(id);
                return;
            }
            boolean ok = manager.reload(id, true);
            WatchedTarget t = watchedById.get(id);
            if (t != null) {
                t.refreshFingerprint();
            }
            if (ok && logger != null) {
                logger.info("Auto-reloaded watched Pkl '" + id + "'.");
            }
        }, debounceMs, TimeUnit.MILLISECONDS);
        pendingReloads.put(id, next);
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
