package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.doc.Description;
import ch.njol.skript.doc.Examples;
import ch.njol.skript.doc.Name;
import ch.njol.skript.doc.Since;
import ch.njol.skript.lang.Expression;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.registration.DefaultSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxInfo;
import org.skriptlang.skript.registration.SyntaxRegistry;

@Name("Last Pkl Error")
@Description({
        "Returns the error message of the most recent Pkl operation, or unset if the last load succeeded.",
        "Right after a load or reload effect, asynchronous or not, it is the result of that very effect. In 'on pkl error' it is the error the event was called for."
})
@Examples({
        "load pkl \"plugins/Skript/data/shop.pkl\" as \"shop\"",
        "if last pkl error is set:",
        "    send \"<red>%last pkl error%\" to console"
})
@Since("1.0.0")
public class ExprPklError extends SimpleExpression<String> {

    public static void register(SyntaxRegistry registry) {
        registry.register(SyntaxRegistry.EXPRESSION, DefaultSyntaxInfos.Expression.builder(ExprPklError.class, String.class)
                .supplier(ExprPklError::new)
                .priority(SyntaxInfo.SIMPLE)
                .addPattern("[the] last pkl error")
                .build());
    }

    @Override
    public boolean init(Expression<?>[] exprs, int matchedPattern, Kleenean isDelayed, ParseResult parseResult) {
        return true;
    }

    @Override
    protected String @Nullable [] get(Event event) {
        String err = SkriptPklPlugin.getInstance().getPklManager().getLastError();
        return err != null ? new String[]{err} : null;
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
        return "the last pkl error";
    }
}
