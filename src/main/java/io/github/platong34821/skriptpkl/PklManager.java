package io.github.platong34821.skriptpkl;

import org.pkl.core.Evaluator;
import org.pkl.core.EvaluatorBuilder;
import org.pkl.core.ModuleSource;
import org.pkl.core.PModule;
import org.pkl.core.PNull;
import org.pkl.core.PObject;
import org.pkl.core.PklException;
import org.pkl.core.ValueRenderer;
import org.pkl.core.ValueRenderers;
import org.pkl.core.project.Project;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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

    private static final Object MISSING = new Object();

    private static final List<Pattern> LOCAL_ALLOWED_MODULES = List.of(
            Pattern.compile("pkl:"),
            Pattern.compile("repl:"),
            Pattern.compile("file:"),
            Pattern.compile("modulepath:")
    );

    private static final List<Pattern> LOCAL_ALLOWED_RESOURCES = List.of(
            Pattern.compile("prop:"),
            Pattern.compile("env:"),
            Pattern.compile("file:"),
            Pattern.compile("modulepath:")
    );

    private final Path baseDir;
    private final Logger logger;
    private final Map<String, LoadedPkl> loaded = new ConcurrentHashMap<>();
    private volatile PklConfig config;
    private volatile PklListener listener;
    private volatile String lastError;

    public PklManager(Path baseDir, Logger logger) {
        this(baseDir, logger, PklConfig.DEFAULT);
    }

    public PklManager(Path baseDir, Logger logger, PklConfig config) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.logger = logger;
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

    public boolean load(
            String rawPath,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        if (rawPath == null || rawPath.isBlank()) {
            recordError(id, "Pkl file path cannot be blank.");
            return false;
        }
        Path resolved = resolveFilePath(rawPath.trim(), id);
        if (resolved == null) {
            return false;
        }
        String effectiveId = (id == null || id.isBlank()) ? defaultIdFor(resolved) : id.trim();
        Map<String, String> propsCopy = copyImmutableMap(externalProperties);
        Map<String, String> envCopy = copyImmutableMap(envVars);
        return loadResolved(resolved, effectiveId, propsCopy, envCopy, false, false);
    }

    public boolean loadText(
            String source,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        if (id == null || id.isBlank()) {
            recordError(null, "Pkl id cannot be blank when loading inline text.");
            return false;
        }
        if (source == null) {
            recordError(id.trim(), "Pkl inline text cannot be null.");
            return false;
        }
        String effectiveId = id.trim();
        Map<String, String> propsCopy = copyImmutableMap(externalProperties);
        Map<String, String> envCopy = copyImmutableMap(envVars);

        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        try {
            EvaluatorBuilder builder = createBuilder(null, propsCopy, envCopy);
            try (Evaluator evaluator = builder.build()) {
                PModule module = evaluator.evaluate(ModuleSource.text(source));
                Map<String, Object> root = PklValueConverter.convertModule(module);
                LoadedPkl entry = new LoadedPkl(effectiveId, null, propsCopy, envCopy, root, module);
                loaded.put(effectiveId, entry);
                lastError = null;
                notifyLoad(entry);
                return true;
            }
        } catch (PklException e) {
            recordError(effectiveId, "Failed to evaluate inline Pkl '" + effectiveId + "': " + e.getMessage());
            return false;
        } catch (Throwable t) {
            recordError(effectiveId, "Unexpected error loading inline Pkl '" + effectiveId + "': "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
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
            recordError(null, "Pkl directory path cannot be blank.");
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

        List<Path> files;
        try (Stream<Path> stream = recursive ? Files.walk(dir) : Files.list(dir)) {
            files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String fileName = p.getFileName().toString();
                        if (!fileName.endsWith(".pkl")) {
                            return false;
                        }
                        if (fileName.equals("PklProject")) {
                            return false;
                        }
                        Path rel = dir.relativize(p);
                        for (PathMatcher matcher : matchers) {
                            if (matcher.matches(p.getFileName()) || matcher.matches(rel)) {
                                return false;
                            }
                        }
                        return true;
                    })
                    .sorted(Comparator.comparing(p -> dir.relativize(p).toString()))
                    .toList();
        } catch (IOException e) {
            recordError(null, "Failed to scan Pkl directory '" + dir + "': " + e.getMessage());
            return Collections.emptyList();
        }

        if (files.isEmpty()) {
            this.lastError = null;
            return Collections.emptyList();
        }

        // Group files by their discovered PklProject so each group reuses a single warm Evaluator.
        Map<Path, List<Path>> byProject = new LinkedHashMap<>();
        for (Path file : files) {
            Path projectFile = findPklProject(file.getParent());
            byProject.computeIfAbsent(projectFile, k -> new ArrayList<>()).add(file);
        }

        List<String> loadedIds = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        try {
            for (Map.Entry<Path, List<Path>> group : byProject.entrySet()) {
                Path projectFile = group.getKey();
                List<Path> groupFiles = group.getValue();
                EvaluatorBuilder builder;
                try {
                    builder = createBuilder(projectFile, propsCopy, envCopy);
                } catch (Throwable t) {
                    String err = "Failed to initialize Pkl evaluator"
                            + (projectFile != null ? " for project " + projectFile : "")
                            + ": " + t.getMessage();
                    recordError(null, err);
                    errors.add(err);
                    continue;
                }

                try (Evaluator evaluator = builder.build()) {
                    for (Path file : groupFiles) {
                        String relName = recursive
                                ? stripPklExtension(dir.relativize(file).toString().replace('\\', '/'))
                                : defaultIdFor(file);
                        String id = safePrefix + relName;
                        if (evaluateWith(evaluator, file, id, propsCopy, envCopy, false, false)) {
                            loadedIds.add(id);
                        } else if (this.lastError != null) {
                            errors.add("[" + id + "] " + this.lastError);
                        }
                    }
                }
            }
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }

        Collections.sort(loadedIds);
        if (errors.isEmpty()) {
            this.lastError = null;
        } else {
            this.lastError = errors.size() + " file(s) failed to load: " + String.join(" | ", errors);
        }
        return loadedIds;
    }

    public boolean reload(String id) {
        return reload(id, false);
    }

    public boolean reload(String id, boolean fromWatcher) {
        if (id == null || id.isBlank()) {
            recordError(null, "Pkl id cannot be blank.");
            return false;
        }
        LoadedPkl existing = loaded.get(id.trim());
        if (existing == null) {
            recordError(id.trim(), "Pkl id '" + id + "' is not loaded.");
            return false;
        }
        if (existing.sourcePath() == null) {
            recordError(existing.id(), "Pkl id '" + existing.id() + "' was loaded from inline text and cannot be reloaded from disk.");
            return false;
        }
        return loadResolved(
                existing.sourcePath(),
                existing.id(),
                existing.externalProperties(),
                existing.environmentVariables(),
                true,
                fromWatcher
        );
    }

    public int reloadAll() {
        int success = 0;
        List<String> errors = new ArrayList<>();
        for (String id : new ArrayList<>(loaded.keySet())) {
            LoadedPkl entry = loaded.get(id);
            if (entry == null || entry.sourcePath() == null) {
                continue;
            }
            if (reload(id, false)) {
                success++;
            } else if (this.lastError != null) {
                errors.add("[" + id + "] " + this.lastError);
            }
        }
        if (errors.isEmpty()) {
            this.lastError = null;
        } else {
            this.lastError = errors.size() + " module(s) failed to reload: " + String.join(" | ", errors);
        }
        return success;
    }

    public boolean unload(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        return loaded.remove(id.trim()) != null;
    }

    public void unloadAll() {
        loaded.clear();
    }

    public boolean isLoaded(String id) {
        return id != null && loaded.containsKey(id.trim());
    }

    public LoadedPkl getLoaded(String id) {
        return id == null ? null : loaded.get(id.trim());
    }

    public Set<String> getLoadedIds() {
        return Collections.unmodifiableSet(loaded.keySet());
    }

    public String getLastError() {
        return lastError;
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
        String prefix = (fullNodes && path != null && !path.isBlank()) ? path.trim() + "." : "";
        if (found instanceof Map<?, ?> map) {
            List<String> keys = new ArrayList<>(map.size());
            for (Object key : map.keySet()) {
                keys.add(prefix + key);
            }
            return keys;
        }
        if (found instanceof List<?> list) {
            List<String> indices = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) {
                indices.add(prefix + i);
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
                String childPath = prefix.isEmpty()
                        ? String.valueOf(entry.getKey())
                        : prefix + "." + entry.getKey();
                out.add(childPath);
                Object val = entry.getValue();
                if (val instanceof Map<?, ?> || val instanceof List<?>) {
                    collectRecursiveNodes(val, childPath, out);
                }
            }
        } else if (node instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                String childPath = prefix.isEmpty() ? String.valueOf(i) : prefix + "." + i;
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
        if (id == null || id.isBlank() || format == null) {
            return null;
        }
        LoadedPkl entry = loaded.get(id.trim());
        if (entry == null || entry.rawModule() == null) {
            return null;
        }

        Object target;
        boolean fullDocument;
        if (path == null || path.isBlank()) {
            target = entry.rawModule();
            fullDocument = true;
        } else {
            target = resolveRawNode(entry.rawModule(), path.trim());
            if (target == MISSING) {
                return null;
            }
            fullDocument = false;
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
            String loc = (path != null && !path.isBlank()) ? " at '" + path + "'" : "";
            recordError(id.trim(), "Failed to render Pkl '" + id + "'" + loc + " as " + format + ": " + e.getMessage());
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

    private EvaluatorBuilder createBuilder(
            Path projectFile,
            Map<String, String> externalProperties,
            Map<String, String> envVars
    ) {
        PklConfig cfg = this.config;
        EvaluatorBuilder builder = EvaluatorBuilder.preconfigured();
        if (projectFile != null) {
            Project project = Project.loadFromPath(projectFile);
            builder.applyFromProject(project);
        }
        if (cfg.restrictToServerRoot()) {
            builder.setRootDir(baseDir);
        }
        if (!cfg.allowNetworkImports()) {
            builder.setAllowedModules(LOCAL_ALLOWED_MODULES);
            builder.setAllowedResources(LOCAL_ALLOWED_RESOURCES);
        }
        if (cfg.evaluationTimeoutSeconds() > 0) {
            builder.setTimeout(Duration.ofSeconds(cfg.evaluationTimeoutSeconds()));
        }
        if (externalProperties != null && !externalProperties.isEmpty()) {
            builder.addExternalProperties(externalProperties);
        }
        if (envVars != null && !envVars.isEmpty()) {
            builder.addEnvironmentVariables(envVars);
        }
        return builder;
    }

    private boolean loadResolved(
            Path resolved,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars,
            boolean isReload,
            boolean fromWatcher
    ) {
        if (!Files.exists(resolved) || !Files.isRegularFile(resolved)) {
            recordError(id, "Pkl file not found: " + resolved);
            return false;
        }

        // GraalVM/Truffle uses the Thread Context ClassLoader to discover PklLanguage via ServiceLoader.
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        try {
            Path projectFile = findPklProject(resolved.getParent());
            EvaluatorBuilder builder = createBuilder(projectFile, externalProperties, envVars);
            try (Evaluator evaluator = builder.build()) {
                return evaluateWith(evaluator, resolved, id, externalProperties, envVars, isReload, fromWatcher);
            }
        } catch (PklException e) {
            recordError(id, "Failed to evaluate Pkl '" + id + "' (" + resolved.getFileName() + "): " + e.getMessage());
            return false;
        } catch (Throwable t) {
            recordError(id, "Unexpected error loading Pkl '" + id + "' (" + resolved + "): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
    }

    private boolean evaluateWith(
            Evaluator evaluator,
            Path resolved,
            String id,
            Map<String, String> externalProperties,
            Map<String, String> envVars,
            boolean isReload,
            boolean fromWatcher
    ) {
        try {
            PModule module = evaluator.evaluate(ModuleSource.path(resolved));
            Map<String, Object> root = PklValueConverter.convertModule(module);
            LoadedPkl entry = new LoadedPkl(id, resolved, externalProperties, envVars, root, module);
            loaded.put(id, entry);
            lastError = null;
            if (isReload) {
                notifyReload(entry, fromWatcher);
            } else {
                notifyLoad(entry);
            }
            return true;
        } catch (PklException e) {
            recordError(id, "Failed to evaluate Pkl '" + id + "' (" + resolved.getFileName() + "): " + e.getMessage());
            return false;
        } catch (Throwable t) {
            recordError(id, "Unexpected error loading Pkl '" + id + "' (" + resolved + "): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        }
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
        if (id == null || id.isBlank()) {
            return MISSING;
        }
        LoadedPkl entry = loaded.get(id.trim());
        if (entry == null) {
            return MISSING;
        }
        if (path == null || path.isBlank()) {
            return entry.root();
        }
        return walkObject(entry.root(), path.trim());
    }

    private Object resolveRawNode(PModule module, String path) {
        return walkObject(module, path);
    }

    private static Object walkObject(Object rootObj, String path) {
        Object current = rootObj;
        if (current instanceof Map<?, ?> map && map.containsKey(path)) {
            return map.get(path);
        }
        if (current instanceof PObject pObj && pObj.getProperties().containsKey(path)) {
            return pObj.getProperties().get(path);
        }

        List<String> segments = splitPath(path);
        for (int i = 0; i < segments.size(); i++) {
            String seg = segments.get(i);
            Map<?, ?> asMap = null;
            if (current instanceof Map<?, ?> map) {
                asMap = map;
            } else if (current instanceof PObject pObj) {
                asMap = pObj.getProperties();
            }

            if (asMap != null) {
                if (asMap.containsKey(seg)) {
                    current = asMap.get(seg);
                    continue;
                }
                if (i + 1 < segments.size()) {
                    String rest = String.join(".", segments.subList(i, segments.size()));
                    if (asMap.containsKey(rest)) {
                        return asMap.get(rest);
                    }
                }
                return MISSING;
            } else if (current instanceof List<?> list) {
                int idx;
                try {
                    idx = Integer.parseInt(seg);
                } catch (NumberFormatException e) {
                    return MISSING;
                }
                if (idx < 0 || idx >= list.size()) {
                    return MISSING;
                }
                current = list.get(idx);
            } else if (current instanceof PNull) {
                return MISSING;
            } else {
                return MISSING;
            }
        }
        return current;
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

    static List<String> splitPath(String path) {
        List<String> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        boolean inDoubleQuotes = false;
        boolean inSingleQuotes = false;

        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '\\' && i + 1 < path.length()) {
                buf.append(path.charAt(++i));
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
            } else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
            } else if ((c == '.' || c == '[' || c == ']') && !inDoubleQuotes && !inSingleQuotes) {
                if (!buf.isEmpty()) {
                    out.add(buf.toString());
                    buf.setLength(0);
                }
            } else {
                buf.append(c);
            }
        }
        if (!buf.isEmpty()) {
            out.add(buf.toString());
        }
        return out;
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
        return stripPklExtension(file.getFileName().toString());
    }

    private static String stripPklExtension(String name) {
        return name.endsWith(".pkl") ? name.substring(0, name.length() - 4) : name;
    }

    private void notifyLoad(LoadedPkl entry) {
        PklListener l = this.listener;
        if (l != null) {
            l.onLoad(entry);
        }
    }

    private void notifyReload(LoadedPkl entry, boolean fromWatcher) {
        PklListener l = this.listener;
        if (l != null) {
            l.onReload(entry, fromWatcher);
        }
    }

    private void recordError(String id, String message) {
        this.lastError = message;
        if (logger != null) {
            logger.warning(message);
        }
        PklListener l = this.listener;
        if (l != null) {
            l.onError(id, message);
        }
    }
}
