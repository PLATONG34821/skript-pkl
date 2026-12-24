package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

public class EffLoadPkl extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffLoadPkl.class)
                .supplier(EffLoadPkl::new)
                .addPatterns(
                        "load [the] pkl [file] %string% [as %-string%]",
                        "reload [the] pkl %string%"
                )
                .build());
    }

    private boolean isReload;
    private Expression<String> pathOrIdExpr;
    private @Nullable Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.isReload = matchedPattern == 1;
        this.pathOrIdExpr = (Expression<String>) exprs[0];
        this.idExpr = (!isReload && exprs.length > 1) ? (Expression<String>) exprs[1] : null;
        return true;
    }

    @Override
    protected void execute(Event event) {
        PklManager manager = SkriptPklPlugin.getInstance().getPklManager();
        String first = pathOrIdExpr.getSingle(event);
        if (first == null || first.isBlank()) {
            return;
        }
        if (isReload) {
            manager.reload(first);
        } else {
            String id = idExpr != null ? idExpr.getSingle(event) : null;
            manager.load(first, id);
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        if (isReload) {
            return "reload pkl " + pathOrIdExpr.toString(event, debug);
        }
        return "load pkl " + pathOrIdExpr.toString(event, debug)
                + (idExpr != null ? " as " + idExpr.toString(event, debug) : "");
    }
}
