package io.github.platong34821.skriptpkl.elements;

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

public class CondPklPathExists extends Condition {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.CONDITION, SyntaxInfo.builder(CondPklPathExists.class)
                .supplier(CondPklPathExists::new)
                .addPatterns(
                        "pkl (0:(path|node)|1:value|2:list) %string% exists (in|from|of) %string%",
                        "pkl (0:(path|node)|1:value|2:list) %string% (does not|doesn't) exist (in|from|of) %string%"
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
            case ANY -> "path";
        };
        return "pkl " + kind + " " + pathExpr.toString(event, debug)
                + (isNegated() ? " does not exist in " : " exists in ") + idExpr.toString(event, debug);
    }
}
