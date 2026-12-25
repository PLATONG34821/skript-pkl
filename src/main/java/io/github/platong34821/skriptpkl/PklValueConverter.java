package io.github.platong34821.skriptpkl;

import org.pkl.core.DataSize;
import org.pkl.core.Duration;
import org.pkl.core.PClassInfo;
import org.pkl.core.PModule;
import org.pkl.core.PNull;
import org.pkl.core.PObject;
import org.pkl.core.Pair;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Converts evaluated Apple Pkl runtime objects into clean, order-preserving Java structures
 * suitable for caching and exposing to Skript.
 */
public final class PklValueConverter {

    private PklValueConverter() {}

    public static Map<String, Object> convertModule(PModule module) {
        if (module == null) {
            return Collections.emptyMap();
        }
        return convertObjectProperties(module.getProperties());
    }

    public static Object convert(Object value) {
        if (value == null || value instanceof PNull) {
            return null;
        }
        if (value instanceof PObject pObj) {
            return holdsOnlyElements(pObj)
                    ? convert(pObj.getProperties().values())
                    : convertObjectProperties(pObj.getProperties());
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object rawKey = entry.getKey();
                if (rawKey == null || rawKey instanceof PNull) {
                    continue;
                }
                out.put(String.valueOf(rawKey), convert(entry.getValue()));
            }
            return Collections.unmodifiableMap(out);
        }
        if (value instanceof Collection<?> col) {
            List<Object> out = new ArrayList<>(col.size());
            for (Object item : col) {
                out.add(convert(item));
            }
            return Collections.unmodifiableList(out);
        }
        if (value instanceof Pair<?, ?> pair) {
            List<Object> out = new ArrayList<>(2);
            out.add(convert(pair.getFirst()));
            out.add(convert(pair.getSecond()));
            return Collections.unmodifiableList(out);
        }
        if (value instanceof Duration pklDuration) {
            return pklDuration.toJavaDuration();
        }
        if (value instanceof DataSize dataSize) {
            return dataSize.inBytes();
        }
        if (value instanceof Pattern pattern) {
            return pattern.pattern();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof String || value instanceof Boolean || value instanceof Number) {
            return value;
        }
        return value.toString();
    }

    /**
     * Copies a module so that untyped blocks holding only elements become lists,
     * which is what Pkl's own renderers make of them ({@code tags { "a"; "b" }} is {@code ["a", "b"]} in JSON).
     */
    static PModule withElementsAsLists(PModule module) {
        return (PModule) elementsToLists(module);
    }

    private static Object elementsToLists(Object value) {
        if (value instanceof PModule module) {
            return new PModule(module.getModuleUri(), module.getModuleName(), module.getClassInfo(),
                    valuesToLists(module.getProperties()));
        }
        if (value instanceof PObject object) {
            return holdsOnlyElements(object)
                    ? elementsToLists(List.copyOf(object.getProperties().values()))
                    : new PObject(object.getClassInfo(), valuesToLists(object.getProperties()));
        }
        if (value instanceof Map<?, ?> map) {
            return valuesToLists(map);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(PklValueConverter::elementsToLists).toList();
        }
        if (value instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            set.forEach(item -> out.add(elementsToLists(item)));
            return out;
        }
        if (value instanceof Pair<?, ?> pair) {
            return new Pair<>(elementsToLists(pair.getFirst()), elementsToLists(pair.getSecond()));
        }
        return value;
    }

    private static <K> Map<K, Object> valuesToLists(Map<K, ?> map) {
        Map<K, Object> out = new LinkedHashMap<>(map.size());
        map.forEach((key, item) -> out.put(key, elementsToLists(item)));
        return out;
    }

    /** Pkl hands over the elements of an untyped block as properties named "0", "1", "2", ... */
    private static boolean holdsOnlyElements(PObject object) {
        if (!object.getClassInfo().equals(PClassInfo.Dynamic) || object.getProperties().isEmpty()) {
            return false;
        }
        int index = 0;
        for (String key : object.getProperties().keySet()) {
            if (!key.equals(String.valueOf(index++))) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> convertObjectProperties(Map<String, Object> props) {
        Map<String, Object> out = new LinkedHashMap<>(props.size());
        for (Map.Entry<String, Object> entry : props.entrySet()) {
            out.put(entry.getKey(), convert(entry.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }
}
