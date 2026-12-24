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
        "Loads and evaluates an Apple Pkl (.pkl) file or inline Pkl text into memory, or reloads an already-loaded Pkl module.",
        "Automatically detects a PklProject in parent directories and supports external properties (prop:key) and environment variables (env:KEY).",
        "Append 'asynchronously' to evaluate Pkl off the main server thread and resume the trigger on the main thread."
})
@Examples({
        "load pkl \"plugins/Skript/data/shop.pkl\" as \"shop\"",
        "load pkl \"plugins/Skript/data/shop.pkl\" as \"shop\" with properties \"env=prod\" and \"mult=1.5\" with env \"MODE=live\" asynchronously",
        "load pkl text \"price = 100\" as \"inline_cfg\"",
        "reload pkl \"shop\" asynchronously"
})
@Since("1.0.0, 1.1.0 (external properties and async), 1.2.0 (inline text and env variables)")
public class EffLoadPkl extends AsyncEffect {

    private record LoadSnapshot(
            PklManager manager,
            String first,
            @Nullable String id,
            Map<String, String> props,
            Map<String, String> envVars
    ) {}

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffLoadPkl.class)
                .supplier(EffLoadPkl::new)
                .addPatterns(
                        "load [the] pkl text %string% as %string% [with propert(y|ies) %-strings%] [with env[ironment] %-strings%] [async:(async|asynchronously)]",
                        "load [the] pkl [file] %string% [as %-string%] [with propert(y|ies) %-strings%] [with env[ironment] %-strings%] [async:(async|asynchronously)]",
                        "reload [the] pkl %string% [async:(async|asynchronously)]"
                )
                .build());
    }

    private final Map<Event, LoadSnapshot> pendingSnapshots =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private int mode; // 0=inline text, 1=file, 2=reload
    private boolean async;
    private Expression<String> primaryExpr;
    private @Nullable Expression<String> idExpr;
    private @Nullable Expression<String> propsExpr;
    private @Nullable Expression<String> envExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.mode = matchedPattern;
        this.async = parseResult.hasTag("async");
        this.primaryExpr = (Expression<String>) exprs[0];
        this.idExpr = (mode != 2 && exprs.length > 1) ? (Expression<String>) exprs[1] : null;
        this.propsExpr = (mode != 2 && exprs.length > 2) ? (Expression<String>) exprs[2] : null;
        this.envExpr = (mode != 2 && exprs.length > 3) ? (Expression<String>) exprs[3] : null;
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
        String first = primaryExpr.getSingle(event);
        if (first == null || (mode != 0 && first.isBlank())) {
            return null;
        }
        if (mode == 2) {
            return new LoadSnapshot(manager, first, null, Collections.emptyMap(), Collections.emptyMap());
        }
        String id = idExpr != null ? idExpr.getSingle(event) : null;
        Map<String, String> props = propsExpr != null
                ? PklManager.parseKeyValuePairs(propsExpr.getArray(event))
                : Collections.emptyMap();
        Map<String, String> envVars = envExpr != null
                ? PklManager.parseKeyValuePairs(envExpr.getArray(event))
                : Collections.emptyMap();
        return new LoadSnapshot(manager, first, id, props, envVars);
    }

    private void executeSnapshot(@Nullable LoadSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        switch (mode) {
            case 0 -> snapshot.manager().loadText(snapshot.first(), snapshot.id(), snapshot.props(), snapshot.envVars());
            case 1 -> snapshot.manager().load(snapshot.first(), snapshot.id(), snapshot.props(), snapshot.envVars());
            default -> snapshot.manager().reload(snapshot.first());
        }
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String suffix = async ? " asynchronously" : "";
        if (mode == 2) {
            return "reload pkl " + primaryExpr.toString(event, debug) + suffix;
        }
        String kind = mode == 0 ? "load pkl text " : "load pkl ";
        return kind + primaryExpr.toString(event, debug)
                + (idExpr != null ? " as " + idExpr.toString(event, debug) : "")
                + (propsExpr != null ? " with properties " + propsExpr.toString(event, debug) : "")
                + (envExpr != null ? " with env " + envExpr.toString(event, debug) : "")
                + suffix;
    }
}
