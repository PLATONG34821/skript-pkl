package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.util.List;
import java.util.Map;

@Name("Load All Pkl From Directory")
@Description({
        "Loads every .pkl file inside a directory (optionally recursively) with an optional ID prefix and glob exclusions.",
        "Reuses a shared Pkl Evaluator per PklProject group for fast bulk loading.",
        "Each file is registered under '<prefix><filename>' (or relative path without .pkl when recursive).",
        "Files and subfolders that cannot be loaded are skipped and summed up in 'last pkl error'.",
        "Supports external properties, environment variables, and asynchronous evaluation."
})
@Examples({
        "load all pkl from directory \"plugins/Skript/data\" excluding \"*_schema.pkl\"",
        "load all pkls from directory \"plugins/Skript/data/configs\" with prefix \"cfg_\" asynchronously",
        "load all pkl from directory \"plugins/MyPlugin/configs\" recursively excluding \"*_schema.pkl\" and \"base.pkl\" with env \"MODE=prod\""
})
@Since("1.1.0, 1.2.0 (shared evaluator and env variables)")
public class EffLoadPklDirectory extends PklLoadEffect {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EFFECT, SyntaxInfo.builder(EffLoadPklDirectory.class)
                .supplier(EffLoadPklDirectory::new)
                .addPattern(
                        "load all pkl[s] from [the] directory %string% [recursive:recursively] [with prefix %-string%] [excluding %-strings%] [with propert(y|ies) %-strings%] [with env[ironment] %-strings%] [async:(async|asynchronously)]"
                )
                .build());
    }

    private boolean recursive;
    private Expression<String> dirExpr;
    private @Nullable Expression<String> prefixExpr;
    private @Nullable Expression<String> excludeExpr;
    private @Nullable Expression<String> propsExpr;
    private @Nullable Expression<String> envExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.recursive = parseResult.hasTag("recursive");
        setAsync(parseResult.hasTag("async"));
        this.dirExpr = (Expression<String>) exprs[0];
        this.prefixExpr = exprs.length > 1 ? (Expression<String>) exprs[1] : null;
        this.excludeExpr = exprs.length > 2 ? (Expression<String>) exprs[2] : null;
        this.propsExpr = exprs.length > 3 ? (Expression<String>) exprs[3] : null;
        this.envExpr = exprs.length > 4 ? (Expression<String>) exprs[4] : null;
        return true;
    }

    @Override
    protected Runnable prepare(PklManager manager, Event event) {
        String dir = dirExpr.getSingle(event);
        String prefix = prefixExpr != null ? prefixExpr.getSingle(event) : null;
        List<String> excludes = excludeExpr != null ? List.of(excludeExpr.getArray(event)) : List.of();
        Map<String, String> props = PklManager.parseKeyValuePairs(propsExpr != null ? propsExpr.getArray(event) : null);
        Map<String, String> envVars = PklManager.parseKeyValuePairs(envExpr != null ? envExpr.getArray(event) : null);
        return () -> manager.loadDirectory(dir, prefix, recursive, excludes, props, envVars);
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "load all pkl from directory " + dirExpr.toString(event, debug)
                + (recursive ? " recursively" : "")
                + (prefixExpr != null ? " with prefix " + prefixExpr.toString(event, debug) : "")
                + (excludeExpr != null ? " excluding " + excludeExpr.toString(event, debug) : "")
                + (propsExpr != null ? " with properties " + propsExpr.toString(event, debug) : "")
                + (envExpr != null ? " with env " + envExpr.toString(event, debug) : "")
                + (isAsync() ? " asynchronously" : "");
    }
}
