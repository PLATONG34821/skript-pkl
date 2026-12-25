package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.PklManager.RenderFormat;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.DefaultSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("Render Pkl")
@Description({
        "Renders a loaded Apple Pkl module (or nested path) into JSON, YAML, Pcf, or Java Properties text using Pkl's native renderers.",
        "If that is not possible, the result is unset and 'last pkl error' holds the reason."
})
@Examples({
        "set {_json} to pkl render \"shop\" as json",
        "set {_yaml} to pkl render \"shop\" at \"items\" as yaml",
        "set {_pcf} to pkl render \"shop\" at \"items.sword\" as pcf"
})
@Since("1.1.0")
public class ExprPklRender extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklRender.class, String.class)
                .supplier(ExprPklRender::new)
                .priority(SyntaxInfo.COMBINED)
                .addPatterns(
                        "pkl render %string% as (1:json|2:yaml|3:pcf|4:properties)",
                        "pkl render %string% at %string% as (1:json|2:yaml|3:pcf|4:properties)"
                )
                .build());
    }

    private RenderFormat format;
    private Expression<String> idExpr;
    private @Nullable Expression<String> pathExpr;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        this.format = switch (parseResult.mark) {
            case 2 -> RenderFormat.YAML;
            case 3 -> RenderFormat.PCF;
            case 4 -> RenderFormat.PROPERTIES;
            default -> RenderFormat.JSON;
        };
        this.idExpr = (Expression<String>) exprs[0];
        this.pathExpr = matchedPattern == 1 ? (Expression<String>) exprs[1] : null;
        return true;
    }

    @Override
    protected String @Nullable [] get(Event event) {
        PklManager manager = SkriptPklPlugin.getInstance().getPklManager();
        String id = idExpr.getSingle(event);
        String path = pathExpr != null ? pathExpr.getSingle(event) : null;
        if (id != null && pathExpr != null && path == null) {
            manager.recordError(id, "Failed to render Pkl '" + id + "': the path is not set.");
            return null;
        }
        String rendered = manager.render(id, path, format);
        return rendered != null ? new String[]{rendered} : null;
    }

    @Override
    public boolean isSingle() {
        return true;
    }

    @Override
    public Class<? extends String> getReturnType() {
        return String.class;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "pkl render " + idExpr.toString(event, debug)
                + (pathExpr != null ? " at " + pathExpr.toString(event, debug) : "")
                + " as " + format.name().toLowerCase();
    }
}
