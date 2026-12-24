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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

@Name("Load All Pkl From Directory")
@Description({
        "Loads every .pkl file inside a directory (optionally recursively) with an optional ID prefix and glob exclusions.",
        "Reuses a shared Pkl Evaluator per PklProject group for fast bulk loading.",
        "Each file is registered under '<prefix><filename>' (or relative path without .pkl when recursive).",
        "Supports external properties, environment variables, and asynchronous evaluation."
})
@Examples({
        "load all pkl from directory \"plugins/Skript/data\" excluding \"*_schema.pkl\"",
        "load all pkls from directory \"plugins/Skript/data/configs\" with prefix \"cfg_\" asynchronously",
        "load all pkl from directory \"plugins/MyPlugin/configs\" recursively excluding \"*_schema.pkl\" and \"base.pkl\" with env \"MODE=prod\""
})
@Since("1.1.0, 1.2.0 (shared evaluator and env variables)")
public class EffLoadPklDirectory extends AsyncEffect {

    private record DirSnapshot(
            PklManager manager,
            String dir,
            @Nullable String prefix,
            List<String> excludes,
            Map<String, String> props,
            Map<String, String> envVars
    ) {}

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffLoadPklDirectory.class)
                .supplier(EffLoadPklDirectory::new)
                .addPattern(
                        "load all pkl[s] from [the] directory %string% [recursive:recursively] [with prefix %-string%] [excluding %-strings%] [with propert(y|ies) %-strings%] [with env[ironment] %-strings%] [async:(async|asynchronously)]"
                )
                .build());
    }

    private final Map<Event, DirSnapshot> pendingSnapshots =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private boolean recursive;
    private boolean async;
    private Expression<String> dirExpr;
    private @Nullable Expression<String> prefixExpr;
    private @Nullable Expression<String> excludeExpr;
    private @Nullable Expression<String> propsExpr;
    private @Nullable Expression<String> envExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.recursive = parseResult.hasTag("recursive");
        this.async = parseResult.hasTag("async");
        this.dirExpr = (Expression<String>) exprs[0];
        this.prefixExpr = exprs.length > 1 ? (Expression<String>) exprs[1] : null;
        this.excludeExpr = exprs.length > 2 ? (Expression<String>) exprs[2] : null;
        this.propsExpr = exprs.length > 3 ? (Expression<String>) exprs[3] : null;
        this.envExpr = exprs.length > 4 ? (Expression<String>) exprs[4] : null;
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
        DirSnapshot snapshot = capture(plugin.getPklManager(), event);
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
        DirSnapshot snapshot = pendingSnapshots.remove(event);
        if (snapshot == null) {
            SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
            if (plugin == null) {
                return;
            }
            snapshot = capture(plugin.getPklManager(), event);
        }
        executeSnapshot(snapshot);
    }

    private @Nullable DirSnapshot capture(PklManager manager, Event event) {
        String dir = dirExpr.getSingle(event);
        if (dir == null || dir.isBlank()) {
            return null;
        }
        String prefix = prefixExpr != null ? prefixExpr.getSingle(event) : null;
        List<String> excludes = excludeExpr != null
                ? new ArrayList<>(Arrays.asList(excludeExpr.getArray(event)))
                : Collections.emptyList();
        Map<String, String> props = propsExpr != null
                ? PklManager.parseKeyValuePairs(propsExpr.getArray(event))
                : Collections.emptyMap();
        Map<String, String> envVars = envExpr != null
                ? PklManager.parseKeyValuePairs(envExpr.getArray(event))
                : Collections.emptyMap();
        return new DirSnapshot(manager, dir, prefix, excludes, props, envVars);
    }

    private void executeSnapshot(@Nullable DirSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        snapshot.manager().loadDirectory(
                snapshot.dir(),
                snapshot.prefix(),
                recursive,
                snapshot.excludes(),
                snapshot.props(),
                snapshot.envVars()
        );
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "load all pkl from directory " + dirExpr.toString(event, debug)
                + (recursive ? " recursively" : "")
                + (prefixExpr != null ? " with prefix " + prefixExpr.toString(event, debug) : "")
                + (excludeExpr != null ? " excluding " + excludeExpr.toString(event, debug) : "")
                + (propsExpr != null ? " with properties " + propsExpr.toString(event, debug) : "")
                + (envExpr != null ? " with env " + envExpr.toString(event, debug) : "")
                + (async ? " asynchronously" : "");
    }
}
