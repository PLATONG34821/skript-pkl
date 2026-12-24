package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.Skript;
import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.TriggerItem;
import ch.njol.skript.util.AsyncEffect;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

@Name("Load / Reload Pkl")
@Description({
        "Loads and evaluates an Apple Pkl (.pkl) file into memory, or reloads an already-loaded Pkl module.",
        "Automatically detects a PklProject in parent directories and supports passing external properties (key=value).",
        "Append 'asynchronously' to evaluate Pkl off the main server thread and resume the trigger on the main thread."
})
@Examples({
        "load pkl \"plugins/Skript/data/shop.pkl\" as \"shop\"",
        "load pkl \"plugins/Skript/data/shop.pkl\" as \"shop\" with properties \"env=prod\" asynchronously",
        "reload pkl \"shop\" asynchronously"
})
@Since("1.0.0, 1.1.0 (external properties and async)")
public class EffLoadPkl extends AsyncEffect {

    private record LoadSnapshot(
            PklManager manager,
            String first,
            @Nullable String id,
            Map<String, String> props
    ) {}

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffLoadPkl.class)
                .supplier(EffLoadPkl::new)
                .addPatterns(
                        "load [the] pkl [file] %string% [as %-string%] [with propert(y|ies) %-strings%] [async:(async|asynchronously)]",
                        "reload [the] pkl %string% [async:(async|asynchronously)]"
                )
                .build());
    }

    private final Map<Event, LoadSnapshot> pendingSnapshots =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private boolean isReload;
    private boolean async;
    private Expression<String> pathOrIdExpr;
    private @Nullable Expression<String> idExpr;
    private @Nullable Expression<String> propsExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.isReload = matchedPattern == 1;
        this.async = parseResult.hasTag("async");
        this.pathOrIdExpr = (Expression<String>) exprs[0];
        this.idExpr = (!isReload && exprs.length > 1) ? (Expression<String>) exprs[1] : null;
        this.propsExpr = (!isReload && exprs.length > 2) ? (Expression<String>) exprs[2] : null;
        if (this.async) {
            getParser().setHasDelayBefore(Kleenean.TRUE);
        }
        return true;
    }

    @Override
    protected @Nullable TriggerItem walk(Event event) {
        SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
        if (plugin == null) {
            return getNext();
        }
        // Evaluate all Skript expressions on the calling (main) thread before handing off to async worker.
        LoadSnapshot snapshot = capture(plugin.getPklManager(), event);
        if (!async) {
            debug(event, true);
            executeSnapshot(snapshot);
            return getNext();
        }
        if (!Skript.getInstance().isEnabled()) {
            return null;
        }
        if (snapshot != null) {
            pendingSnapshots.put(event, snapshot);
        }
        return super.walk(event);
    }

    @Override
    protected void execute(Event event) {
        LoadSnapshot snapshot = pendingSnapshots.remove(event);
        if (snapshot == null) {
            SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
            if (plugin == null) {
                return;
            }
            snapshot = capture(plugin.getPklManager(), event);
        }
        executeSnapshot(snapshot);
    }

    private @Nullable LoadSnapshot capture(PklManager manager, Event event) {
        String first = pathOrIdExpr.getSingle(event);
        if (first == null || first.isBlank()) {
            return null;
        }
        if (isReload) {
            return new LoadSnapshot(manager, first, null, Collections.emptyMap());
        }
        String id = idExpr != null ? idExpr.getSingle(event) : null;
        Map<String, String> props = propsExpr != null
                ? PklManager.parseExternalProperties(propsExpr.getArray(event))
                : Collections.emptyMap();
        return new LoadSnapshot(manager, first, id, props);
    }

    private void executeSnapshot(@Nullable LoadSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        if (isReload) {
            snapshot.manager().reload(snapshot.first());
        } else {
            snapshot.manager().load(snapshot.first(), snapshot.id(), snapshot.props());
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String suffix = async ? " asynchronously" : "";
        if (isReload) {
            return "reload pkl " + pathOrIdExpr.toString(event, debug) + suffix;
        }
        return "load pkl " + pathOrIdExpr.toString(event, debug)
                + (idExpr != null ? " as " + idExpr.toString(event, debug) : "")
                + (propsExpr != null ? " with properties " + propsExpr.toString(event, debug) : "")
                + suffix;
    }
}
