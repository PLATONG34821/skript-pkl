package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.skript.util.Timespan;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.DefaultSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Name("Pkl Value / List")
@Description({
        "Reads a single scalar value or a list (Listing/List/Set) from a loaded Apple Pkl module by dot-path.",
        "Supports nested list indexing (e.g. 'items.0.name'), quoted dotted keys, and automatically converts Pkl Durations into Skript Timespans.",
        "Objects inside a list are returned as text. Loop 'pkl nodes' of the list to read their fields."
})
@Examples({
        "set {_name} to pkl value \"items.sword.name\" from \"shop\"",
        "set {_price} to pkl value \"items.sword.price\" from \"shop\"",
        "loop pkl list \"tiers\" from \"shop\":"
})
@Since("1.0.0")
public class ExprPklValue extends SimpleExpression<Object> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklValue.class, Object.class)
                .supplier(ExprPklValue::new)
                .priority(SyntaxInfo.COMBINED)
                .addPattern("pkl (1:value|2:list) %string% (from|of|in) %string%")
                .build());
    }

    private boolean isList;
    private Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.isList = parseResult.mark == 2;
        this.pathExpr = (Expression<String>) exprs[0];
        this.idExpr = (Expression<String>) exprs[1];
        return true;
    }

    @Override
    protected Object @Nullable [] get(Event event) {
        String path = pathExpr.getSingle(event);
        String id = idExpr.getSingle(event);
        if (path == null || id == null) {
            return null;
        }
        PklManager manager = SkriptPklPlugin.getInstance().getPklManager();
        if (isList) {
            List<Object> list = manager.getList(id, path);
            if (list == null) {
                return null;
            }
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item != null) {
                    out.add(adaptForSkript(item));
                }
            }
            return out.toArray(new Object[0]);
        }
        Object val = manager.getValue(id, path);
        if (val == null) {
            return null;
        }
        return new Object[]{adaptForSkript(val)};
    }

    private static Object adaptForSkript(Object value) {
        if (value instanceof Duration javaDuration) {
            // Skript has no negative timespans.
            return Timespan.fromDuration(javaDuration.isNegative() ? Duration.ZERO : javaDuration);
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return value.toString(); // a variable cannot hold the object itself and would stay empty
        }
        return value;
    }

    @Override
    public boolean isSingle() {
        return !isList;
    }

    @Override
    public Class<?> getReturnType() {
        return Object.class;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "pkl " + (isList ? "list" : "value") + " " + pathExpr.toString(event, debug)
                + " from " + idExpr.toString(event, debug);
    }
}
