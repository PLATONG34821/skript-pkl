package io.github.platong34821.skriptpkl.elements;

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
import java.util.List;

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
            Object[] out = new Object[list.size()];
            for (int i = 0; i < list.size(); i++) {
                out[i] = adaptForSkript(list.get(i));
            }
            return out;
        }
        Object val = manager.getValue(id, path);
        if (val == null) {
            return null;
        }
        return new Object[]{adaptForSkript(val)};
    }

    private static Object adaptForSkript(Object value) {
        if (value instanceof Duration javaDuration) {
            return Timespan.fromDuration(javaDuration);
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
