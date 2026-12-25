package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Condition;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;
import org.skriptlang.skript.util.Priority;

@Name("Pkl Is Empty")
@Description("Checks whether a loaded Apple Pkl module or a specific path (map, list, string, or missing/null) is empty.")
@Examples({
        "if pkl \"shop\" is empty:",
        "if pkl list \"items.sword.tags\" in \"shop\" is empty:",
        "if pkl path \"items\" in \"shop\" is not empty:"
})
@Since("1.1.0")
public class CondPklEmpty extends Condition {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.CONDITION, SyntaxInfo.builder(CondPklEmpty.class)
                .supplier(CondPklEmpty::new)
                .priority(Priority.before(SyntaxInfo.SIMPLE))
                .addPatterns(
                        "pkl %string% is empty",
                        "pkl %string% (is not|isn't) empty",
                        "pkl (path|node|list|map) %string% (in|from|of) %string% is empty",
                        "pkl (path|node|list|map) %string% (in|from|of) %string% (is not|isn't) empty"
                )
                .build());
    }

    private @Nullable Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        if (matchedPattern == 0 || matchedPattern == 1) {
            this.pathExpr = null;
            this.idExpr = (Expression<String>) exprs[0];
            setNegated(matchedPattern == 1);
        } else {
            this.pathExpr = (Expression<String>) exprs[0];
            this.idExpr = (Expression<String>) exprs[1];
            setNegated(matchedPattern == 3);
        }
        return true;
    }

    @Override
    public boolean check(Event event) {
        String id = idExpr.getSingle(event);
        String path = pathExpr != null ? pathExpr.getSingle(event) : null;
        boolean unsetPath = pathExpr != null && path == null;
        boolean empty = id == null || unsetPath || SkriptPklPlugin.getInstance().getPklManager().isEmpty(id, path);
        return isNegated() != empty;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String target = pathExpr != null
                ? "pkl path " + pathExpr.toString(event, debug) + " in " + idExpr.toString(event, debug)
                : "pkl " + idExpr.toString(event, debug);
        return target + (isNegated() ? " is not empty" : " is empty");
    }
}
