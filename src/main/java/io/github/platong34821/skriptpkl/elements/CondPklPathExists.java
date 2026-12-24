package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Condition;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager.PathCheck;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;
import org.skriptlang.skript.util.Priority;

@Name("Pkl Path Exists")
@Description("Checks whether a path, scalar value, list, or map exists in a loaded Apple Pkl module.")
@Examples({
        "if pkl path \"items.sword\" exists in \"shop\":",
        "if pkl value \"items.sword.price\" exists in \"shop\":",
        "if pkl list \"tiers\" exists in \"shop\":",
        "if pkl map \"items\" exists in \"shop\":"
})
@Since("1.0.0, 1.1.0 (map check)")
public class CondPklPathExists extends Condition {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.CONDITION, SyntaxInfo.builder(CondPklPathExists.class)
                .supplier(CondPklPathExists::new)
                .priority(Priority.before(SyntaxInfo.SIMPLE))
                .addPatterns(
                        "pkl (0:(path|node)|1:value|2:list|3:map) %string% exists (in|from|of) %string%",
                        "pkl (0:(path|node)|1:value|2:list|3:map) %string% (does not|doesn't) exist (in|from|of) %string%"
                )
                .build());
    }

    private PathCheck checkType;
    private Expression<String> pathExpr;
    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.checkType = switch (parseResult.mark) {
            case 1 -> PathCheck.VALUE;
            case 2 -> PathCheck.LIST;
            case 3 -> PathCheck.MAP;
            default -> PathCheck.ANY;
        };
        this.pathExpr = (Expression<String>) exprs[0];
        this.idExpr = (Expression<String>) exprs[1];
        setNegated(matchedPattern == 1);
        return true;
    }

    @Override
    public boolean check(Event event) {
        String path = pathExpr.getSingle(event);
        String id = idExpr.getSingle(event);
        boolean exists = path != null && id != null
                && SkriptPklPlugin.getInstance().getPklManager().pathExists(id, path, checkType);
        return isNegated() != exists;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String kind = switch (checkType) {
            case VALUE -> "value";
            case LIST -> "list";
            case MAP -> "map";
            default -> "path";
        };
        return "pkl " + kind + " " + pathExpr.toString(event, debug)
                + (isNegated() ? " does not exist in " : " exists in ") + idExpr.toString(event, debug);
    }
}
