package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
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

@Name("Pkl Keys / Nodes")
@Description({
        "Returns child keys, direct dot-joined node paths, or all recursive nested node paths from a loaded Apple Pkl module.",
        "Preserves exact Pkl declaration order.",
        "Node paths quote keys that contain dots, brackets or quotes, so each of them can be used as a path again."
})
@Examples({
        "loop pkl keys \"items\" from \"shop\":",
        "loop pkl keys from \"shop\":",
        "loop pkl nodes \"items\" from \"shop\":",
        "loop pkl all nodes \"items\" from \"shop\":",
        "loop pkl nodes with keys \"items\" from \"shop\":"
})
@Since("1.0.0, 1.1.0 (recursive all nodes / nodes with keys)")
public class ExprPklKeys extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklKeys.class, String.class)
                .supplier(ExprPklKeys::new)
                .priority(SyntaxInfo.COMBINED)
                .addPatterns(
                        "pkl (1:(keys|node[ ]keys)|2:nodes|3:(all nodes|nodes with keys)) %string% (from|of|in) %string%",
                        "pkl (1:(keys|node[ ]keys)|2:nodes|3:(all nodes|nodes with keys)) (from|of|in) %string%"
                )
                .build());
    }

    private int mode; // 1=keys, 2=nodes (1 level), 3=recursive all nodes
    private @Nullable Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.mode = parseResult.mark;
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
        if (pathExpr != null && path == null) {
            return null; // an unset path is not the whole module
        }
        PklManager manager = SkriptPklPlugin.getInstance().getPklManager();
        List<String> result = (mode == 3)
                ? manager.getRecursiveNodes(id, path)
                : manager.getKeys(id, path, mode == 2);
        if (result == null) {
            return null;
        }
        return result.toArray(new String[0]);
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
        String kind = switch (mode) {
            case 2 -> "nodes";
            case 3 -> "all nodes";
            default -> "keys";
        };
        if (pathExpr != null) {
            return "pkl " + kind + " " + pathExpr.toString(event, debug) + " from " + idExpr.toString(event, debug);
        }
        return "pkl " + kind + " from " + idExpr.toString(event, debug);
    }
}
