package io.github.platong34821.skriptpkl;

import org.pkl.core.PObject;
import org.pkl.core.Pair;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Finds values by path, such as {@code items.sword.tags.0}, {@code tags[0]} or {@code items."essentials.fly".name}.
 */
final class PklPath {

    static final Object MISSING = new Object();

    private PklPath() {}

    /** Returns the value at {@code path}, or {@link #MISSING}. A value that is null in Pkl is returned as null. */
    static Object find(Object root, String path) {
        Object whole = child(root, path);
        return whole != MISSING ? whole : walk(root, path);
    }

    /** Writes a key so that {@link #find} reads it back as one key. */
    static String quote(String key) {
        boolean plain = !key.isEmpty()
                && key.equals(key.trim())
                && key.chars().noneMatch(c -> ".[]\"'\\".indexOf(c) >= 0);
        return plain ? key : '"' + key.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /** Appends a key to a path; the path of the module itself is empty. */
    static String join(String path, Object key) {
        String quoted = quote(String.valueOf(key));
        return path.isEmpty() ? quoted : path + "." + quoted;
    }

    private static Object walk(Object node, String rest) {
        // First the regular reading: separators split the path, quotes and backslashes protect them.
        int pos = 0;
        while (pos < rest.length() && isSeparator(rest.charAt(pos))) {
            pos++;
        }
        if (pos == rest.length()) {
            return node;
        }
        StringBuilder key = new StringBuilder();
        char quote = 0;
        for (; pos < rest.length(); pos++) {
            char c = rest.charAt(pos);
            if (c == '\\' && pos + 1 < rest.length()) {
                key.append(rest.charAt(++pos));
            } else if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    key.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (isSeparator(c)) {
                break;
            } else {
                key.append(c);
            }
        }
        String regular = key.toString();
        Object found = step(node, regular, rest.substring(pos));
        if (found != MISSING) {
            return found;
        }

        // Then literally, longest key first: "items.essentials.fly.name", "items.Bob's Sword", "slot[1]".
        String literal = isSeparator(rest.charAt(0)) ? rest.substring(1) : rest;
        for (int end = literal.length(); end > 0; end--) {
            if (end == literal.length() || isSeparator(literal.charAt(end))) {
                String literalKey = literal.substring(0, end);
                found = literalKey.equals(regular) ? MISSING : step(node, literalKey, literal.substring(end));
                if (found != MISSING) {
                    return found;
                }
            }
        }
        return MISSING;
    }

    private static Object step(Object node, String key, String rest) {
        Object next = child(node, key);
        return next == MISSING ? MISSING : walk(next, rest);
    }

    private static boolean isSeparator(char c) {
        return c == '.' || c == '[' || c == ']';
    }

    /** Works on converted values as well as on Pkl's own, where map keys can be numbers and lists can be sets. */
    private static Object child(Object node, String key) {
        if (node instanceof PObject object) {
            node = object.getProperties();
        }
        if (node instanceof Map<?, ?> map) {
            if (map.containsKey(key)) {
                return map.get(key);
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String) && key.equals(String.valueOf(entry.getKey()))) {
                    return entry.getValue();
                }
            }
            return MISSING;
        }
        if (node instanceof Pair<?, ?> pair) {
            node = Arrays.asList(pair.getFirst(), pair.getSecond());
        }
        if (node instanceof Collection<?> items) {
            int index;
            try {
                index = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                return MISSING;
            }
            if (index < 0 || index >= items.size()) {
                return MISSING;
            }
            return (items instanceof List<?> list ? list : new ArrayList<>(items)).get(index);
        }
        return MISSING;
    }
}
