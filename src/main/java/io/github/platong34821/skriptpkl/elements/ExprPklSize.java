package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.DefaultSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("Pkl Size")
@Description("Returns the number of entries in a Pkl map/object/module or elements in a Pkl list.")
@Examples({
        "set {_count} to pkl size of \"items\" from \"shop\"",
        "set {_rootCount} to pkl size from \"shop\""
})
@Since("1.1.0")
public class ExprPklSize extends SimpleExpression<Long> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklSize.class, Long.class)
                .supplier(ExprPklSize::new)
                .priority(SyntaxInfo.COMBINED)
                .addPatterns(
                        "pkl size of %string% (from|in) %string%",
                        "pkl size (from|of|in) %string%"
                )
                .build());
    }

    private @Nullable Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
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
    protected Long @Nullable [] get(Event event) {
        String id = idExpr.getSingle(event);
        if (id == null) {
            return null;
        }
        String path = pathExpr != null ? pathExpr.getSingle(event) : null;
        if (pathExpr != null && path == null) {
            return null; // an unset path is not the whole module
        }
        Long size = SkriptPklPlugin.getInstance().getPklManager().getSize(id, path);
        return size != null ? new Long[]{size} : null;
    }

    @Override
    public boolean isSingle() {
        return true;
    }

    @Override
    public Class<? extends Long> getReturnType() {
        return Long.class;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        if (pathExpr != null) {
            return "pkl size of " + pathExpr.toString(event, debug) + " from " + idExpr.toString(event, debug);
        }
        return "pkl size of " + idExpr.toString(event, debug);
    }
}
