package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.lang.Condition;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

public class CondPklLoaded extends Condition {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.CONDITION, SyntaxInfo.builder(CondPklLoaded.class)
                .supplier(CondPklLoaded::new)
                .addPatterns(
                        "pkl %string% is loaded",
                        "pkl %string% (is not|isn't) loaded"
                )
                .build());
    }

    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.idExpr = (Expression<String>) exprs[0];
        setNegated(matchedPattern == 1);
        return true;
    }

    @Override
    public boolean check(Event event) {
        String id = idExpr.getSingle(event);
        boolean loaded = id != null && SkriptPklPlugin.getInstance().getPklManager().isLoaded(id);
        return isNegated() != loaded;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "pkl " + idExpr.toString(event, debug) + (isNegated() ? " is not loaded" : " is loaded");
    }
}
