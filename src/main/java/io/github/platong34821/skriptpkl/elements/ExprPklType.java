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

@Name("Pkl Type")
@Description("Returns the resolved type of a Pkl node: 'string', 'number', 'boolean', 'duration', 'list', 'map', or 'null'.")
@Examples({
        "set {_t} to pkl type of \"items.sword\" from \"shop\"",
        "if pkl type of \"tiers\" from \"shop\" is \"list\":"
})
@Since("1.1.0")
public class ExprPklType extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklType.class, String.class)
                .supplier(ExprPklType::new)
                .priority(SyntaxInfo.COMBINED)
                .addPattern("pkl type of %string% (from|of|in) %string%")
                .build());
    }

    private Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.pathExpr = (Expression<String>) exprs[0];
        this.idExpr = (Expression<String>) exprs[1];
        return true;
    }

    @Override
    protected String @Nullable [] get(Event event) {
        String path = pathExpr.getSingle(event);
        String id = idExpr.getSingle(event);
        if (path == null || id == null) {
            return null;
        }
        String type = SkriptPklPlugin.getInstance().getPklManager().getType(id, path);
        return type != null ? new String[]{type} : null;
    }

    @Override
    public boolean isSingle() {
        return true;
    }

    @Override
    public Class<? extends String> getReturnType() {
        return String.class;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "pkl type of " + pathExpr.toString(event, debug) + " from " + idExpr.toString(event, debug);
    }
}
