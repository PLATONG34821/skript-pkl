package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.DefaultSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.List;

public class ExprPklKeys extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklKeys.class, String.class)
                .supplier(ExprPklKeys::new)
                .priority(SyntaxInfo.COMBINED)
                .addPatterns(
                        "pkl (1:(keys|node[ ]keys)|2:nodes) %string% (from|of|in) %string%",
                        "pkl (1:(keys|node[ ]keys)|2:nodes) (from|of|in) %string%"
                )
                .build());
    }

    private boolean fullNodes;
    private @Nullable Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.fullNodes = parseResult.mark == 2;
        if (matchedPattern == 0) {
            this.pathExpr = (Expression<String>) exprs[0];
            this.idExpr = (Expression<String>) exprs[1];
        } else {
            this.pathExpr = null;
            this.idExpr = (Expression<String>) exprs[0];
        }
        return true;
    }

    @Override
    protected String @Nullable [] get(Event event) {
        String id = idExpr.getSingle(event);
        if (id == null) {
            return null;
        }
        String path = pathExpr != null ? pathExpr.getSingle(event) : null;
        PklManager manager = SkriptPklPlugin.getInstance().getPklManager();
        List<String> keys = manager.getKeys(id, path, fullNodes);
        if (keys == null) {
            return null;
        }
        return keys.toArray(new String[0]);
    }

    @Override
    public boolean isSingle() {
        return false;
    }

    @Override
    public Class<? extends String> getReturnType() {
        return String.class;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String kind = fullNodes ? "nodes" : "keys";
        if (pathExpr != null) {
            return "pkl " + kind + " " + pathExpr.toString(event, debug) + " from " + idExpr.toString(event, debug);
        }
        return "pkl " + kind + " from " + idExpr.toString(event, debug);
    }
}
