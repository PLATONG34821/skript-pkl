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

import java.util.Map;
import java.util.Objects;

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
public class EffLoadPkl extends PklLoadEffect {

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

    private int mode; // 0=inline text, 1=file, 2=reload
    private Expression<String> primaryExpr;
    private @Nullable Expression<String> idExpr;
    private @Nullable Expression<String> propsExpr;
    private @Nullable Expression<String> envExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.mode = matchedPattern;
        setAsync(parseResult.hasTag("async"));
        this.primaryExpr = (Expression<String>) exprs[0];
        this.idExpr = (mode != 2 && exprs.length > 1) ? (Expression<String>) exprs[1] : null;
        this.propsExpr = (mode != 2 && exprs.length > 2) ? (Expression<String>) exprs[2] : null;
        this.envExpr = (mode != 2 && exprs.length > 3) ? (Expression<String>) exprs[3] : null;
        return true;
    }

    @Override
    protected Runnable prepare(PklManager manager, Event event) {
        String first = primaryExpr.getSingle(event);
        if (mode == 2) {
            return () -> manager.reload(first);
        }
        // An unset 'as {_id}' is reported as an error. Only a missing 'as' stands for the file name.
        String id = idExpr != null ? Objects.requireNonNullElse(idExpr.getSingle(event), "") : null;
        Map<String, String> props = PklManager.parseKeyValuePairs(propsExpr != null ? propsExpr.getArray(event) : null);
        Map<String, String> envVars = PklManager.parseKeyValuePairs(envExpr != null ? envExpr.getArray(event) : null);
        return mode == 0
                ? () -> manager.loadText(first, id, props, envVars)
                : () -> manager.load(first, id, props, envVars);
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        String suffix = isAsync() ? " asynchronously" : "";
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
