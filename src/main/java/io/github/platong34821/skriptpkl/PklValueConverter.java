package io.github.platong34821.skriptpkl;

import org.pkl.core.DataSize;
import org.pkl.core.Duration;
import org.pkl.core.PModule;
import org.pkl.core.PNull;
import org.pkl.core.PObject;
import org.pkl.core.Pair;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
            return convertObjectProperties(pObj.getProperties());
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
        if (value instanceof String || value instanceof Boolean || value instanceof Number) {
            return value;
        }
        return value.toString();
    }

    private static Map<String, Object> convertObjectProperties(Map<String, Object> props) {
        Map<String, Object> out = new LinkedHashMap<>(props.size());
        for (Map.Entry<String, Object> entry : props.entrySet()) {
            out.put(entry.getKey(), convert(entry.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }
}
