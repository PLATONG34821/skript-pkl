package io.github.platong34821.skriptpkl;

import org.pkl.core.Evaluator;
import org.pkl.core.ModuleSource;
import org.pkl.core.PModule;
import org.pkl.core.PklException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Evaluates and caches Apple Pkl modules in memory with fast dot-path lookup.
 */
public final class PklManager {

    public enum PathCheck {
        ANY,
        VALUE,
        LIST
    }

    public record LoadedPkl(String id, Path sourcePath, Map<String, Object> root) {}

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
        if (rawPath == null || rawPath.isBlank()) {
            recordError("Pkl file path cannot be blank.");
            return false;
        }
        Path resolved = resolveFilePath(rawPath.trim());
        String effectiveId = (id == null || id.isBlank()) ? defaultIdFor(resolved) : id.trim();
        return loadResolved(resolved, effectiveId);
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
        return loadResolved(existing.sourcePath(), existing.id());
    }

    public int reloadAll() {
        int success = 0;
        for (String id : new ArrayList<>(loaded.keySet())) {
            if (reload(id)) {
                success++;
            }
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

    public boolean pathExists(String id, String path, PathCheck check) {
        Object found = resolveNode(id, path);
        if (found == MISSING) {
            return false;
        }
        return switch (check) {
            case ANY -> true;
            case VALUE -> found != null && !(found instanceof Map<?, ?>) && !(found instanceof List<?>);
            case LIST -> found instanceof List<?>;
        };
    }

    private boolean loadResolved(Path resolved, String id) {
        if (!Files.exists(resolved) || !Files.isRegularFile(resolved)) {
            recordError("Pkl file not found: " + resolved);
            return false;
        }

        // GraalVM/Truffle uses the Thread Context ClassLoader to discover PklLanguage via ServiceLoader.
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(PklManager.class.getClassLoader());
        try (Evaluator evaluator = Evaluator.preconfigured()) {
            PModule module = evaluator.evaluate(ModuleSource.path(resolved));
            Map<String, Object> root = PklValueConverter.convertModule(module);
            loaded.put(id, new LoadedPkl(id, resolved, root));
            lastError = null;
            return true;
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

        String trimmed = path.trim();
        Object current = entry.root();

        // Direct literal key shortcut (allows keys that contain dots without quoting)
        if (entry.root().containsKey(trimmed)) {
            return entry.root().get(trimmed);
        }

        List<String> segments = splitPath(trimmed);
        for (int i = 0; i < segments.size(); i++) {
            String seg = segments.get(i);
            if (current instanceof Map<?, ?> map) {
                if (map.containsKey(seg)) {
                    current = map.get(seg);
                    continue;
                }
                // Check if remaining joined segments match a literal dotted key in this map
                if (i + 1 < segments.size()) {
                    String rest = String.join(".", segments.subList(i, segments.size()));
                    if (map.containsKey(rest)) {
                        return map.get(rest);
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
            } else {
                return MISSING;
            }
        }
        return current;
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
            } else if (c == '.' && !inDoubleQuotes && !inSingleQuotes) {
                if (!buf.isEmpty()) {
                    out.add(buf.toString());
                    buf.setLength(0);
                }
            } else if (c == '[' && !inDoubleQuotes && !inSingleQuotes) {
                if (!buf.isEmpty()) {
                    out.add(buf.toString());
                    buf.setLength(0);
                }
            } else if (c == ']' && !inDoubleQuotes && !inSingleQuotes) {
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
        Path p = Path.of(rawPath);
        if (p.isAbsolute() && Files.exists(p)) {
            return p.normalize();
        }
        String rel = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
        Path fromBase = baseDir.resolve(rel).normalize();
        if (Files.exists(fromBase) || !p.isAbsolute()) {
            return fromBase;
        }
        return p.normalize();
    }

    public static String defaultIdFor(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".pkl") ? name.substring(0, name.length() - 4) : name;
    }

    private void recordError(String message) {
        this.lastError = message;
        if (logger != null) {
            logger.warning(message);
        }
    }
}
