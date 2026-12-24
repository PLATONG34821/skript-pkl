package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

public class EffUnloadPkl extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffUnloadPkl.class)
                .supplier(EffUnloadPkl::new)
                .addPattern("unload [the] pkl %string%")
                .build());
    }

    private Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.idExpr = (Expression<String>) exprs[0];
        return true;
    }

    @Override
    protected void execute(Event event) {
        String id = idExpr.getSingle(event);
        if (id != null && !id.isBlank()) {
            SkriptPklPlugin.getInstance().getPklManager().unload(id);
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "unload pkl " + idExpr.toString(event, debug);
    }
}
