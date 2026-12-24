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
import java.util.stream.Stream;

/**
 * Evaluates and caches Apple Pkl modules in memory with fast dot-path lookup,
 * PklProject auto-discovery, external properties, directory loading, recursive traversal,
 * and native JSON/YAML/Pcf/Properties rendering.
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

    public record LoadedPkl(
            String id,
            Path sourcePath,
            Map<String, String> externalProperties,
            Map<String, Object> root,
            PModule rawModule
    ) {}

    private static final Object MISSING = new Object();

    private final Path baseDir;
    private final Logger logger;
    private final Map<String, LoadedPkl> loaded = new ConcurrentHashMap<>();
    private volatile String lastError;

    public PklManager(Path baseDir, Logger logger) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.logger = logger;
    }

    public boolean load(String rawPath, String id) {
        return load(rawPath, id, Collections.emptyMap());
    }

    public boolean load(String rawPath, String id, Map<String, String> externalProperties) {
        if (rawPath == null || rawPath.isBlank()) {
            recordError("Pkl file path cannot be blank.");
            return false;
        }
        Path resolved = resolveFilePath(rawPath.trim());
        if (resolved == null) {
            return false;
        }
        String effectiveId = (id == null || id.isBlank()) ? defaultIdFor(resolved) : id.trim();
        Map<String, String> propsCopy = externalProperties == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(externalProperties));
        return loadResolved(resolved, effectiveId, propsCopy);
    }

    public List<String> loadDirectory(
            String rawDir,
            String prefix,
            boolean recursive,
            List<String> excludePatterns,
            Map<String, String> externalProperties
    ) {
        if (rawDir == null || rawDir.isBlank()) {
            recordError("Pkl directory path cannot be blank.");
            return Collections.emptyList();
        }
        Path dir = resolveFilePath(rawDir.trim());
        if (dir == null) {
            return Collections.emptyList();
        }
        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            recordError("Pkl directory not found: " + dir);
            return Collections.emptyList();
        }

        List<PathMatcher> matchers = buildExcludeMatchers(excludePatterns);
        if (matchers == null) {
            return Collections.emptyList();
        }
        String safePrefix = prefix == null ? "" : prefix;
        Map<String, String> propsCopy = externalProperties == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(externalProperties));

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
            recordError("Failed to scan Pkl directory '" + dir + "': " + e.getMessage());
            return Collections.emptyList();
        }

        List<String> loadedIds = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Path file : files) {
            String relName = recursive
                    ? stripPklExtension(dir.relativize(file).toString().replace('\\', '/'))
                    : defaultIdFor(file);
            String id = safePrefix + relName;
            if (loadResolved(file, id, propsCopy)) {
                loadedIds.add(id);
            } else if (this.lastError != null) {
                errors.add("[" + id + "] " + this.lastError);
            }
        }
        if (errors.isEmpty()) {
            this.lastError = null;
        } else {
            this.lastError = errors.size() + " file(s) failed to load: " + String.join(" | ", errors);
        }
        return loadedIds;
    }

    public boolean reload(String id) {
        if (id == null || id.isBlank()) {
            recordError("Pkl id cannot be blank.");
            return false;
        }
        LoadedPkl existing = loaded.get(id.trim());
        if (existing == null) {
            recordError("Pkl id '" + id + "' is not loaded.");
            return false;
        }
        return loadResolved(existing.sourcePath(), existing.id(), existing.externalProperties());
    }

    public int reloadAll() {
        int success = 0;
        List<String> errors = new ArrayList<>();
        for (String id : new ArrayList<>(loaded.keySet())) {
            if (reload(id)) {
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
            recordError("Failed to render Pkl '" + id + "'" + loc + " as " + format + ": " + e.getMessage());
            return null;
        }
    }

    public static Map<String, String> parseExternalProperties(String[] entries) {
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

    private boolean loadResolved(Path resolved, String id, Map<String, String> externalProperties) {
        if (!Files.exists(resolved) || !Files.isRegularFile(resolved)) {
            recordError("Pkl file not found: " + resolved);
            return false;
        }

        // GraalVM/Truffle uses the Thread Context ClassLoader to discover PklLanguage via ServiceLoader.
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        try {
            EvaluatorBuilder builder = EvaluatorBuilder.preconfigured();
            Path projectFile = findPklProject(resolved.getParent());
            if (projectFile != null) {
                Project project = Project.loadFromPath(projectFile);
                builder.applyFromProject(project);
            }
            if (externalProperties != null && !externalProperties.isEmpty()) {
                builder.addExternalProperties(externalProperties);
            }
            try (Evaluator evaluator = builder.build()) {
                PModule module = evaluator.evaluate(ModuleSource.path(resolved));
                Map<String, Object> root = PklValueConverter.convertModule(module);
                loaded.put(id, new LoadedPkl(id, resolved, externalProperties, root, module));
                lastError = null;
                return true;
            }
        } catch (PklException e) {
            recordError("Failed to evaluate Pkl '" + id + "' (" + resolved.getFileName() + "): " + e.getMessage());
            return false;
        } catch (Throwable t) {
            recordError("Unexpected error loading Pkl '" + id + "' (" + resolved + "): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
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
                recordError("Invalid exclude pattern '" + pat + "': " + e.getMessage());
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

    private Path resolveFilePath(String rawPath) {
        try {
            String normalizedSlashes = rawPath.replace('\\', '/');
            Path p = Path.of(normalizedSlashes);
            if (p.isAbsolute() && Files.exists(p)) {
                return p.normalize();
            }
            String rel = normalizedSlashes;
            while (rel.startsWith("/")) {
                rel = rel.substring(1);
            }
            Path fromBase = baseDir.resolve(rel).normalize();
            if (Files.exists(fromBase) || !p.isAbsolute()) {
                return fromBase;
            }
            return p.normalize();
        } catch (InvalidPathException e) {
            recordError("Invalid Pkl path '" + rawPath + "': " + e.getMessage());
            return null;
        }
    }

    public static String defaultIdFor(Path file) {
        return stripPklExtension(file.getFileName().toString());
    }

    private static String stripPklExtension(String name) {
        return name.endsWith(".pkl") ? name.substring(0, name.length() - 4) : name;
    }

    private void recordError(String message) {
        this.lastError = message;
        if (logger != null) {
            logger.warning(message);
        }
    }
}
