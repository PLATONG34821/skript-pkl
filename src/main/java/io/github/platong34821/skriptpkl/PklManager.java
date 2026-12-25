package io.github.platong34821.skriptpkl;

import org.pkl.core.ModuleSource;
import org.pkl.core.PModule;
import org.pkl.core.PObject;
import org.pkl.core.PklException;
import org.pkl.core.ValueRenderer;
import org.pkl.core.ValueRenderers;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Evaluates and caches Apple Pkl modules in memory with fast dot-path lookup,
 * PklProject auto-discovery, external properties, environment variables, inline text evaluation,
 * shared-Evaluator directory batch loading, sandboxed root/network/timeout controls,
 * recursive traversal, lifecycle listeners, and native JSON/YAML/Pcf/Properties rendering.
 */
public final class PklManager {

    public enum PathCheck {
        ANY,
        VALUE,
        LIST,
        MAP
    }

    public enum RenderFormat {
        JSON,
        YAML,
        PCF,
        PROPERTIES
    }

    public interface PklListener {
        default void onLoad(LoadedPkl entry) {}
        default void onReload(LoadedPkl entry, boolean fromWatcher) {}
        default void onError(String id, String error) {}
    }

    public record LoadedPkl(
            String id,
            Path sourcePath,
            Map<String, String> externalProperties,
            Map<String, String> environmentVariables,
            Map<String, Object> root,
            PModule rawModule
    ) {}

    private enum Cause {
        LOAD,
        RELOAD,
        WATCHER
    }

    /** A file together with the values it is evaluated with. */
    private record Source(Path path, Map<String, String> properties, Map<String, String> environment) {}

    /**
     * A module in memory.
     *
     * @param startedAt position of its evaluation among all evaluations
     * @param fileState the file as it was right before the evaluation, null for inline text
     */
    private record Cached(LoadedPkl entry, long startedAt, FileState fileState) {}

    /** A file that could not be loaded, remembered so that {@code watch} can load it once it has been fixed. */
    private record FailedLoad(Source source, FileState fileState) {}

    /** The file behind an id, and what it looked like when it was last evaluated. */
    record WatchableFile(Path path, FileState lastEvaluated) {}

    private static final Object MISSING = PklPath.MISSING;

    private final Path baseDir;
    private final Logger logger;
    private final PklSandbox sandbox;
    private final Map<String, Cached> loaded = new ConcurrentHashMap<>();
    private final Map<String, FailedLoad> failedLoads = new ConcurrentHashMap<>();
    private final AtomicLong evaluations = new AtomicLong();
    private volatile PklConfig config;
    private volatile PklListener listener;
    private volatile String lastError;

    /** Holds the error of the operation running on this thread when it must not touch {@link #lastError}. */
    private final ThreadLocal<String[]> detachedError = new ThreadLocal<>();

    /** The errors (id and message) that the listener is being told about on this thread. */
    private final ThreadLocal<Set<List<String>>> errorsBeingReported = ThreadLocal.withInitial(HashSet::new);

    public PklManager(Path baseDir, Logger logger) {
        this(baseDir, logger, PklConfig.DEFAULT);
    }

    public PklManager(Path baseDir, Logger logger, PklConfig config) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.logger = logger;
        this.sandbox = new PklSandbox(this.baseDir, logger);
        this.config = config == null ? PklConfig.DEFAULT : config;
    }

    public PklConfig getConfig() {
        return config;
    }

    public void setConfig(PklConfig config) {
        this.config = config == null ? PklConfig.DEFAULT : config;
    }

    public void setListener(PklListener listener) {
        this.listener = listener;
    }

    public boolean load(String rawPath, String id) {
        return load(rawPath, id, Collections.emptyMap(), Collections.emptyMap());
    }

    public boolean load(String rawPath, String id, Map<String, String> externalProperties) {
        return load(rawPath, id, externalProperties, Collections.emptyMap());
    }

    /** Loads a file as {@code id}, or under its own file name when {@code id} is null. */
    public boolean load(
            String rawPath,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        if (rawPath == null || rawPath.isBlank()) {
            return fail(id, "Pkl file path is blank or not set.");
        }
        Path resolved = resolveFilePath(rawPath.trim(), id);
        if (resolved == null) {
            return false;
        }
        String effectiveId = id == null ? defaultIdFor(resolved) : id.trim();
        if (effectiveId.isEmpty()) {
            return fail(null, "Pkl id for '" + rawPath.trim() + "' is blank or not set.");
        }
        Source source = new Source(resolved, copyImmutableMap(externalProperties), copyImmutableMap(envVars));
        return loadFile(effectiveId, source, Cause.LOAD);
    }

    public boolean loadText(
            String source,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        if (id == null || id.isBlank()) {
            return fail(null, "Pkl id is blank or not set (inline text needs one).");
        }
        String effectiveId = id.trim();
        if (source == null) {
            return fail(effectiveId, "Pkl inline text is not set.");
        }
        Map<String, String> propsCopy = copyImmutableMap(externalProperties);
        Map<String, String> envCopy = copyImmutableMap(envVars);

        LoadedPkl entry;
        long startedAt = evaluations.incrementAndGet();
        ClassLoader prevTccl = usePklClassLoader();
        try (PklSandbox.Session session = sandbox.open(null, config, propsCopy, envCopy)) {
            PModule module = session.evaluate(ModuleSource.text(source));
            Map<String, Object> root = PklValueConverter.convertModule(module);
            entry = new LoadedPkl(effectiveId, null, propsCopy, envCopy, root, module);
        } catch (PklException e) {
            return fail(effectiveId, "Failed to evaluate inline Pkl '" + effectiveId + "': " + e.getMessage());
        } catch (Throwable t) {
            return fail(effectiveId, "Unexpected error loading inline Pkl '" + effectiveId + "': "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
        store(new Cached(entry, startedAt, null), Cause.LOAD);
        return true;
    }

    public List<String> loadDirectory(
            String rawDir,
            String prefix,
            boolean recursive,
            List<String> excludePatterns,
            Map<String, String> externalProperties
    ) {
        return loadDirectory(rawDir, prefix, recursive, excludePatterns, externalProperties, Collections.emptyMap());
    }

    public List<String> loadDirectory(
            String rawDir,
            String prefix,
            boolean recursive,
            List<String> excludePatterns,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        if (rawDir == null || rawDir.isBlank()) {
            recordError(null, "Pkl directory path is blank or not set.");
            return Collections.emptyList();
        }
        Path dir = resolveFilePath(rawDir.trim(), null);
        if (dir == null) {
            return Collections.emptyList();
        }
        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            recordError(null, "Pkl directory not found: " + dir);
            return Collections.emptyList();
        }

        List<PathMatcher> matchers = buildExcludeMatchers(excludePatterns);
        if (matchers == null) {
            return Collections.emptyList();
        }
        String safePrefix = prefix == null ? "" : prefix;
        Map<String, String> propsCopy = copyImmutableMap(externalProperties);
        Map<String, String> envCopy = copyImmutableMap(envVars);

        List<String> loadedIds = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // Group files by their discovered PklProject so each group reuses a single warm Evaluator.
        Map<Path, List<Path>> byProject = new LinkedHashMap<>();
        for (Path file : findPklFiles(dir, recursive, matchers, errors)) {
            Path projectFile = findPklProject(file.getParent());
            byProject.computeIfAbsent(projectFile, k -> new ArrayList<>()).add(file);
        }

        ClassLoader prevTccl = usePklClassLoader();
        try {
            for (Map.Entry<Path, List<Path>> group : byProject.entrySet()) {
                Path projectFile = group.getKey();
                PklSandbox.Session session;
                try {
                    session = sandbox.open(projectFile, config, propsCopy, envCopy);
                } catch (Throwable t) {
                    String err = "Failed to initialize Pkl evaluator"
                            + (projectFile != null ? " for project " + projectFile : "")
                            + ": " + t.getMessage();
                    recordError(null, err);
                    errors.add(err);
                    continue;
                }

                try (session) {
                    for (Path file : group.getValue()) {
                        String relName = recursive
                                ? stripPklExtension(dir.relativize(file).toString().replace('\\', '/'))
                                : defaultIdFor(file);
                        String id = (safePrefix + relName).trim();
                        if (evaluate(session, id, new Source(file, propsCopy, envCopy), Cause.LOAD)) {
                            loadedIds.add(id);
                        } else {
                            errors.add("[" + id + "] " + getLastError());
                        }
                    }
                }
            }
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }

        Collections.sort(loadedIds);
        setLastError(errors.isEmpty()
                ? null
                : errors.size() + " file(s) failed to load: " + String.join(" | ", errors));
        return loadedIds;
    }

    public boolean reload(String id) {
        return reload(id, false);
    }

    public boolean reload(String id, boolean fromWatcher) {
        if (id == null || id.isBlank()) {
            return fail(null, "Pkl id is blank or not set.");
        }
        LoadedPkl existing = getLoaded(id);
        if (existing == null) {
            return fail(id.trim(), "Pkl id '" + id + "' is not loaded.");
        }
        if (existing.sourcePath() == null) {
            return fail(existing.id(), "Pkl id '" + existing.id() + "' was loaded from inline text and cannot be reloaded from disk.");
        }
        Source source = new Source(existing.sourcePath(), existing.externalProperties(), existing.environmentVariables());
        return loadFile(existing.id(), source, fromWatcher ? Cause.WATCHER : Cause.RELOAD);
    }

    /** Reloads a watched id after {@code file} changed. If loading that file failed before, it is loaded now. */
    boolean reloadWatched(String id, Path file) {
        FailedLoad failed = failedLoads.get(id);
        if (failed != null && failed.source().path().equals(file)) {
            return loadFile(id, failed.source(), Cause.WATCHER);
        }
        return reload(id, true);
    }

    public int reloadAll() {
        int success = 0;
        List<String> errors = new ArrayList<>();
        for (String id : new ArrayList<>(loaded.keySet())) {
            LoadedPkl entry = getLoaded(id);
            if (entry == null || entry.sourcePath() == null) {
                continue;
            }
            if (reload(id, false)) {
                success++;
            } else {
                errors.add("[" + id + "] " + getLastError());
            }
        }
        setLastError(errors.isEmpty()
                ? null
                : errors.size() + " module(s) failed to reload: " + String.join(" | ", errors));
        return success;
    }

    public boolean unload(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        failedLoads.remove(id.trim());
        return loaded.remove(id.trim()) != null;
    }

    public void unloadAll() {
        failedLoads.clear();
        loaded.clear();
    }

    public boolean isLoaded(String id) {
        return id != null && loaded.containsKey(id.trim());
    }

    public LoadedPkl getLoaded(String id) {
        Cached cached = id == null ? null : loaded.get(id.trim());
        return cached == null ? null : cached.entry();
    }

    public Set<String> getLoadedIds() {
        return Collections.unmodifiableSet(loaded.keySet());
    }

    /**
     * Returns the file an id was last loaded from, even if that load failed.
     * Returns null for an id that is unknown or came from inline text.
     */
    WatchableFile getWatchableFile(String id) {
        FailedLoad failed = failedLoads.get(id.trim());
        if (failed != null) {
            return new WatchableFile(failed.source().path(), failed.fileState());
        }
        Cached cached = loaded.get(id.trim());
        return cached == null || cached.entry().sourcePath() == null
                ? null
                : new WatchableFile(cached.entry().sourcePath(), cached.fileState());
    }

    /** Returns the error of the most recent operation, or null if it succeeded. */
    public String getLastError() {
        String[] own = detachedError.get();
        return own != null ? own[0] : lastError;
    }

    public void setLastError(String error) {
        String[] own = detachedError.get();
        if (own != null) {
            own[0] = error;
        } else {
            lastError = error;
        }
    }

    /**
     * Runs an operation off the main thread without touching the last error that scripts see,
     * and returns the error it ended with. The caller hands that over with {@link #setLastError} when it is due.
     */
    public String runDetached(Runnable operation) {
        String[] own = new String[1];
        detachedError.set(own);
        try {
            operation.run();
        } finally {
            detachedError.remove();
        }
        return own[0];
    }

    /** Runs code that sees {@code error} as the last error, whatever that code does to it, and then restores it. */
    public void withLastError(String error, Runnable code) {
        String previous = getLastError();
        setLastError(error);
        try {
            code.run();
        } finally {
            setLastError(previous);
        }
    }

    public Object getValue(String id, String path) {
        Object found = resolveNode(id, path);
        if (found == MISSING || found == null) {
            return null;
        }
        if (found instanceof Map<?, ?> || found instanceof List<?>) {
            return null;
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    public List<Object> getList(String id, String path) {
        Object found = resolveNode(id, path);
        if (found instanceof List<?> list) {
            return (List<Object>) list;
        }
        return null;
    }

    public List<String> getKeys(String id, String path, boolean fullNodes) {
        Object found = resolveNode(id, path);
        if (found == MISSING || found == null) {
            return null;
        }
        String parent = path == null ? "" : path.trim();
        if (found instanceof Map<?, ?> map) {
            List<String> keys = new ArrayList<>(map.size());
            for (Object key : map.keySet()) {
                keys.add(fullNodes ? PklPath.join(parent, key) : String.valueOf(key));
            }
            return keys;
        }
        if (found instanceof List<?> list) {
            List<String> indices = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) {
                indices.add(fullNodes ? PklPath.join(parent, i) : String.valueOf(i));
            }
            return indices;
        }
        return null;
    }

    public List<String> getRecursiveNodes(String id, String path) {
        Object found = resolveNode(id, path);
        if (found == MISSING || found == null) {
            return null;
        }
        if (!(found instanceof Map<?, ?>) && !(found instanceof List<?>)) {
            return null;
        }
        List<String> out = new ArrayList<>();
        String base = (path == null || path.isBlank()) ? "" : path.trim();
        collectRecursiveNodes(found, base, out);
        return out;
    }

    private static void collectRecursiveNodes(Object node, String prefix, List<String> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String childPath = PklPath.join(prefix, entry.getKey());
                out.add(childPath);
                Object val = entry.getValue();
                if (val instanceof Map<?, ?> || val instanceof List<?>) {
                    collectRecursiveNodes(val, childPath, out);
                }
            }
        } else if (node instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                String childPath = PklPath.join(prefix, i);
                out.add(childPath);
                Object val = list.get(i);
                if (val instanceof Map<?, ?> || val instanceof List<?>) {
                    collectRecursiveNodes(val, childPath, out);
                }
            }
        }
    }

    public boolean isEmpty(String id, String path) {
        Object found = resolveNode(id, path);
        if (found == MISSING || found == null) {
            return true;
        }
        if (found instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        if (found instanceof Collection<?> col) {
            return col.isEmpty();
        }
        if (found instanceof String s) {
            return s.isEmpty();
        }
        return false;
    }

    public Long getSize(String id, String path) {
        Object found = resolveNode(id, path);
        if (found == MISSING || found == null) {
            return null;
        }
        if (found instanceof Map<?, ?> map) {
            return (long) map.size();
        }
        if (found instanceof Collection<?> col) {
            return (long) col.size();
        }
        return null;
    }

    public String getType(String id, String path) {
        Object found = resolveNode(id, path);
        if (found == MISSING) {
            return null;
        }
        if (found == null) {
            return "null";
        }
        if (found instanceof Map<?, ?>) {
            return "map";
        }
        if (found instanceof List<?>) {
            return "list";
        }
        if (found instanceof String) {
            return "string";
        }
        if (found instanceof Boolean) {
            return "boolean";
        }
        if (found instanceof Number) {
            return "number";
        }
        if (found instanceof Duration) {
            return "duration";
        }
        return found.getClass().getSimpleName().toLowerCase();
    }

    public boolean pathExists(String id, String path, PathCheck check) {
        Object found = resolveNode(id, path);
        if (found == MISSING) {
            return false;
        }
        return switch (check) {
            case ANY -> true;
            case VALUE -> found != null && !(found instanceof Map<?, ?>) && !(found instanceof List<?>);
            case LIST -> found instanceof List<?>;
            case MAP -> found instanceof Map<?, ?>;
        };
    }

    public String render(String id, String path, RenderFormat format) {
        if (format == null) {
            return null;
        }
        if (id == null || id.isBlank()) {
            recordError(null, "Failed to render Pkl: the id is blank or not set.");
            return null;
        }
        boolean fullDocument = path == null || path.isBlank();
        String location = "'" + id.trim() + "'" + (fullDocument ? "" : " at '" + path.trim() + "'");
        LoadedPkl entry = getLoaded(id);
        if (entry == null) {
            recordError(id, "Failed to render Pkl " + location + ": it is not loaded.");
            return null;
        }

        // Properties files have no lists, so there the elements of an untyped block stay numbered keys.
        PModule module = format == RenderFormat.PROPERTIES
                ? entry.rawModule()
                : PklValueConverter.withElementsAsLists(entry.rawModule());
        Object target = fullDocument ? module : PklPath.find(module, path.trim());
        if (target == MISSING) {
            recordError(id, "Failed to render Pkl " + location + ": there is nothing at this path.");
            return null;
        }

        try {
            StringWriter writer = new StringWriter();
            ValueRenderer renderer = switch (format) {
                case JSON -> ValueRenderers.json(writer, "  ", false);
                case YAML -> ValueRenderers.yaml(writer, 2, false, false);
                case PCF -> ValueRenderers.pcf(writer, "  ", false, false);
                case PROPERTIES -> ValueRenderers.properties(writer, false, false);
            };
            if (fullDocument || (format == RenderFormat.PROPERTIES && (target instanceof PObject || target instanceof Map<?, ?>))) {
                renderer.renderDocument(target);
            } else {
                renderer.renderValue(target);
            }
            return writer.toString();
        } catch (Exception e) {
            recordError(id, "Failed to render Pkl " + location + " as " + format + ": " + e.getMessage());
            return null;
        }
    }

    public static Map<String, String> parseExternalProperties(String[] entries) {
        return parseKeyValuePairs(entries);
    }

    public static Map<String, String> parseKeyValuePairs(String[] entries) {
        if (entries == null || entries.length == 0) {
            return Collections.emptyMap();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            int eq = entry.indexOf('=');
            if (eq <= 0) {
                out.put(entry.trim(), "true");
            } else {
                String k = entry.substring(0, eq).trim();
                String v = entry.substring(eq + 1);
                if (!k.isEmpty()) {
                    out.put(k, v);
                }
            }
        }
        return out;
    }

    private boolean loadFile(String id, Source source, Cause cause) {
        FileState fileState = FileState.of(source.path());
        if (fileState == null) {
            return failLoad(id, source, null, cause, "Pkl file not found: " + source.path());
        }
        ClassLoader prevTccl = usePklClassLoader();
        try {
            PklSandbox.Session session;
            try {
                session = sandbox.open(
                        findPklProject(source.path().getParent()), config, source.properties(), source.environment());
            } catch (Throwable t) {
                return failLoad(id, source, fileState, cause, describe(id, source, t));
            }
            try (session) {
                return evaluate(session, id, source, cause);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
    }

    private boolean evaluate(PklSandbox.Session session, String id, Source source, Cause cause) {
        long startedAt = evaluations.incrementAndGet();
        FileState fileState = FileState.of(source.path()); // read first: a save during the evaluation must show up later
        LoadedPkl entry;
        try {
            PModule module = session.evaluate(ModuleSource.path(source.path()));
            Map<String, Object> root = PklValueConverter.convertModule(module);
            entry = new LoadedPkl(id, source.path(), source.properties(), source.environment(), root, module);
        } catch (Throwable t) {
            return failLoad(id, source, fileState, cause, describe(id, source, t));
        }
        store(new Cached(entry, startedAt, fileState), cause);
        return true;
    }

    private boolean failLoad(String id, Source source, FileState fileState, Cause cause, String message) {
        if (cause == Cause.LOAD) {
            failedLoads.put(id, new FailedLoad(source, fileState));
        }
        return fail(id, message);
    }

    private static String describe(String id, Source source, Throwable t) {
        return t instanceof PklException
                ? "Failed to evaluate Pkl '" + id + "' (" + source.path().getFileName() + "): " + t.getMessage()
                : "Unexpected error loading Pkl '" + id + "' (" + source.path() + "): "
                        + t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    /**
     * Puts an evaluated module into memory and tells the listener. A reload is dropped if the id was unloaded
     * while it ran, or if an evaluation that started later has already been stored.
     */
    private void store(Cached cached, Cause cause) {
        setLastError(null);
        LoadedPkl entry = cached.entry();
        String id = entry.id();
        FailedLoad failed = failedLoads.get(id);
        boolean loadedAfterAll = failed != null
                && failed.source().equals(new Source(entry.sourcePath(), entry.externalProperties(), entry.environmentVariables()))
                && failedLoads.remove(id, failed);
        if (cause == Cause.LOAD || loadedAfterAll) {
            failedLoads.remove(id);
            loaded.put(id, cached);
        } else if (loaded.computeIfPresent(id, (key, current) ->
                current.startedAt() < cached.startedAt() ? cached : current) != cached) {
            return;
        }
        PklListener l = this.listener;
        if (l == null) {
            return;
        }
        if (cause == Cause.LOAD) {
            l.onLoad(entry);
        } else {
            l.onReload(entry, cause == Cause.WATCHER);
        }
    }

    /** GraalVM/Truffle uses the Thread Context ClassLoader to discover PklLanguage via ServiceLoader. */
    private static ClassLoader usePklClassLoader() {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        return previous;
    }

    /** Lists the .pkl files of a folder in a stable order. Subfolders that cannot be read are reported and skipped. */
    private List<Path> findPklFiles(Path dir, boolean recursive, List<PathMatcher> excludes, List<String> errors) {
        List<Path> files = new ArrayList<>();
        try {
            Files.walkFileTree(dir, EnumSet.of(FileVisitOption.FOLLOW_LINKS), recursive ? Integer.MAX_VALUE : 1, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attrs) {
                    if (config.restrictToServerRoot() && Files.isSymbolicLink(folder) && !PklSandbox.isInside(baseDir, folder)) {
                        report("Access denied (path is outside server root): " + folder);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile() && file.getFileName().toString().endsWith(".pkl")
                            && excludes.stream().noneMatch(m -> m.matches(file.getFileName()) || m.matches(dir.relativize(file)))) {
                        files.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    if (!(e instanceof FileSystemLoopException)) { // a link to one of its own parent folders
                        report("Cannot read '" + file + "' (" + e.getClass().getSimpleName() + ")");
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path folder, IOException e) {
                    if (e != null) {
                        visitFileFailed(folder, e);
                    }
                    return FileVisitResult.CONTINUE;
                }

                private void report(String error) {
                    recordError(null, error);
                    errors.add(error);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e); // cannot happen, the visitor handles every error
        }
        files.sort(Comparator.comparing(file -> dir.relativize(file).toString()));
        return files;
    }

    private Path findPklProject(Path startDir) {
        Path cur = startDir;
        while (cur != null) {
            Path candidate = cur.resolve("PklProject");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            if (cur.equals(baseDir)) {
                break;
            }
            cur = cur.getParent();
        }
        return null;
    }

    private Object resolveNode(String id, String path) {
        LoadedPkl entry = getLoaded(id);
        if (entry == null) {
            return MISSING;
        }
        if (path == null || path.isBlank()) {
            return entry.root();
        }
        return PklPath.find(entry.root(), path.trim());
    }

    private List<PathMatcher> buildExcludeMatchers(List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) {
            return Collections.emptyList();
        }
        List<PathMatcher> matchers = new ArrayList<>(patterns.size());
        for (String pat : patterns) {
            if (pat == null || pat.isBlank()) {
                continue;
            }
            String trimmed = pat.trim();
            String spec = trimmed.startsWith("glob:") || trimmed.startsWith("regex:")
                    ? trimmed
                    : "glob:" + trimmed;
            try {
                matchers.add(FileSystems.getDefault().getPathMatcher(spec));
            } catch (IllegalArgumentException e) {
                recordError(null, "Invalid exclude pattern '" + pat + "': " + e.getMessage());
                return null;
            }
        }
        return matchers;
    }

    private Path resolveFilePath(String rawPath, String id) {
        try {
            String normalizedSlashes = rawPath.replace('\\', '/');
            Path p = Path.of(normalizedSlashes);
            Path candidate;
            if (p.isAbsolute() && Files.exists(p)) {
                candidate = p.normalize();
            } else {
                String rel = normalizedSlashes;
                while (rel.startsWith("/")) {
                    rel = rel.substring(1);
                }
                Path fromBase = baseDir.resolve(rel).normalize();
                if (Files.exists(fromBase) || !p.isAbsolute()) {
                    candidate = fromBase;
                } else {
                    candidate = p.normalize();
                }
            }
            if (config.restrictToServerRoot() && !candidate.startsWith(baseDir)) {
                recordError(id, "Access denied (path is outside server root): " + candidate);
                return null;
            }
            return candidate;
        } catch (InvalidPathException e) {
            recordError(id, "Invalid Pkl path '" + rawPath + "': " + e.getMessage());
            return null;
        }
    }

    private static Map<String, String> copyImmutableMap(Map<String, String> map) {
        if (map == null || map.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    public static String defaultIdFor(Path file) {
        return stripPklExtension(file.getFileName().toString()).trim();
    }

    private static String stripPklExtension(String name) {
        return name.endsWith(".pkl") ? name.substring(0, name.length() - 4) : name;
    }

    private boolean fail(String id, String message) {
        recordError(id, message);
        return false;
    }

    /**
     * Logs an error, makes it the last error and tells the listener. A listener that causes the same error again
     * while it handles it is not told a second time, because that would never end.
     */
    public void recordError(String id, String message) {
        setLastError(message);
        if (logger != null) {
            logger.warning(message);
        }
        PklListener l = this.listener;
        if (l == null) {
            return;
        }
        String eventId = id == null || id.isBlank() ? null : id.trim();
        List<String> error = Arrays.asList(eventId, message);
        Set<List<String>> beingReported = errorsBeingReported.get();
        if (beingReported.add(error)) {
            try {
                l.onError(eventId, message);
            } finally {
                beingReported.remove(error);
            }
        }
    }
}
