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

@Name("Watch / Unwatch Pkl")
@Description({
        "Enables or disables automatic hot-reloading when a loaded .pkl file changes on disk.",
        "When a watched file is modified and saved, skript-pkl automatically reloads it and fires 'on pkl reload' (or 'on pkl error' if invalid).",
        "Also works right after a load that failed: the file is then loaded as soon as it has been fixed."
})
@Examples({
        "watch pkl \"shop\"",
        "unwatch pkl \"shop\"",
        "unwatch all watched pkls"
})
@Since("1.2.0, 1.3.0 (files that failed to load)")
public class EffWatchPkl extends Effect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffWatchPkl.class)
                .supplier(EffWatchPkl::new)
                .priority(Priority.before(SyntaxInfo.SIMPLE))
                .addPatterns(
                        "unwatch all [watched] pkl[s]",
                        "watch [the] pkl %string%",
                        "unwatch [the] pkl %string%"
                )
                .build());
    }

    private int mode; // 0=unwatch all, 1=watch, 2=unwatch
    private @Nullable Expression<String> idExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.mode = matchedPattern;
        this.idExpr = matchedPattern == 0 ? null : (Expression<String>) exprs[0];
        return true;
    }

    @Override
    protected void execute(Event event) {
        SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        if (mode == 0) {
            plugin.getFileWatcher().unwatchAll();
            return;
        }
        String id = idExpr != null ? idExpr.getSingle(event) : null;
        if (mode == 2) {
            plugin.getFileWatcher().unwatch(id);
        } else if (id == null || id.isBlank()) {
            plugin.getPklManager().recordError(null, "Cannot watch Pkl: the id is blank or not set.");
        } else if (!plugin.getFileWatcher().watch(id)) {
            plugin.getPklManager().recordError(id, "Cannot watch Pkl '" + id.trim() + "': it was not loaded from a file.");
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return switch (mode) {
            case 0 -> "unwatch all watched pkls";
            case 1 -> "watch pkl " + (idExpr != null ? idExpr.toString(event, debug) : "");
            default -> "unwatch pkl " + (idExpr != null ? idExpr.toString(event, debug) : "");
        };
    }
}
