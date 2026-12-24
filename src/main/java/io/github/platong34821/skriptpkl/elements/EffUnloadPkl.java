package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;
import org.skriptlang.skript.util.Priority;

@Name("Unload Pkl")
@Description("Unloads a cached Apple Pkl module (or all loaded modules) from memory.")
@Examples({
        "unload pkl \"shop\"",
        "unload all loaded pkls"
})
@Since("1.0.0, 1.1.0 (unload all)")
public class EffUnloadPkl extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffUnloadPkl.class)
                .supplier(EffUnloadPkl::new)
                .priority(Priority.before(SyntaxInfo.SIMPLE))
                .addPatterns(
                        "unload all [loaded] pkl[s]",
                        "unload [the] pkl %string%"
                )
                .build());
    }

    private boolean unloadAll;
    private @Nullable Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.unloadAll = matchedPattern == 0;
        this.idExpr = unloadAll ? null : (Expression<String>) exprs[0];
        return true;
    }

    @Override
    protected void execute(Event event) {
        SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        if (unloadAll) {
            plugin.getFileWatcher().unwatchAll();
            plugin.getPklManager().unloadAll();
            return;
        }
        String id = idExpr != null ? idExpr.getSingle(event) : null;
        if (id != null && !id.isBlank()) {
            plugin.getFileWatcher().unwatch(id);
            plugin.getPklManager().unload(id);
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return unloadAll ? "unload all loaded pkls" : "unload pkl " + (idExpr != null ? idExpr.toString(event, debug) : "");
    }
}
