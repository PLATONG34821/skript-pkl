package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.lang.Literal;
import ch.njol.skript.lang.SkriptEvent;
import ch.njol.skript.lang.SkriptParser.ParseResult;
import io.github.platong34821.skriptpkl.events.PklErrorEvent;
import io.github.platong34821.skriptpkl.events.PklLoadEvent;
import io.github.platong34821.skriptpkl.events.PklReloadEvent;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.addon.SkriptAddon;
import org.skriptlang.skript.bukkit.lang.eventvalue.EventValue;
import org.skriptlang.skript.bukkit.lang.eventvalue.EventValueRegistry;
import org.skriptlang.skript.bukkit.registration.BukkitSyntaxInfos;
import org.skriptlang.skript.registration.SyntaxRegistry;

public class EvtPkl extends SkriptEvent {

    public static void register(SkriptAddon addon) {
        SyntaxRegistry registry = addon.syntaxRegistry();
        registry.register(BukkitSyntaxInfos.Event.KEY, BukkitSyntaxInfos.Event.builder(EvtPkl.class, "Pkl Load")
                .supplier(EvtPkl::new)
                .addEvent(PklLoadEvent.class)
                .addPattern("pkl load [of %-string%]")
                .addDescription("Called when an Apple Pkl module finishes loading. Use 'event-string' to get the loaded module ID.")
                .addExamples(
                        "on pkl load:",
                        "    send \"Loaded Pkl: %event-string%\" to console",
                        "on pkl load of \"shop\":",
                        "    send \"Shop loaded!\" to console"
                )
                .addSince("1.2.0")
                .build());

        registry.register(BukkitSyntaxInfos.Event.KEY, BukkitSyntaxInfos.Event.builder(EvtPkl.class, "Pkl Reload")
                .supplier(EvtPkl::new)
                .addEvent(PklReloadEvent.class)
                .addPattern("pkl reload [of %-string%]")
                .addDescription("Called when an Apple Pkl module is reloaded manually, via /skpkl reload, or automatically by 'watch pkl', which includes a watched file that could not be loaded before. Use 'event-string' for the module ID.")
                .addExamples(
                        "on pkl reload of \"shop\":",
                        "    send \"Shop config refreshed!\" to console"
                )
                .addSince("1.2.0")
                .build());

        registry.register(BukkitSyntaxInfos.Event.KEY, BukkitSyntaxInfos.Event.builder(EvtPkl.class, "Pkl Error")
                .supplier(EvtPkl::new)
                .addEvent(PklErrorEvent.class)
                .addPattern("pkl error [of %-string%]")
                .addDescription("Called whenever an Apple Pkl evaluation, validation, or render error occurs. Use 'event-string' for the module ID (if known) and 'last pkl error' for the error message.")
                .addExamples(
                        "on pkl error:",
                        "    send \"<red>Pkl error (%event-string%): %last pkl error%\" to console"
                )
                .addSince("1.2.0")
                .build());

        EventValueRegistry evRegistry = addon.registry(EventValueRegistry.class);
        if (evRegistry != null) {
            evRegistry.register(EventValue.simple(PklLoadEvent.class, String.class, PklLoadEvent::getPklId));
            evRegistry.register(EventValue.simple(PklReloadEvent.class, String.class, PklReloadEvent::getPklId));
            evRegistry.register(EventValue.simple(PklErrorEvent.class, String.class, PklErrorEvent::getPklId));
        }
    }

    private @Nullable Literal<String> filterId;

    @SuppressWarnings("unchecked")
    @Override
    public boolean init(Literal<?>[] args, int matchedPattern, ParseResult parseResult) {
        this.filterId = args.length > 0 ? (Literal<String>) args[0] : null;
        return true;
    }

    @Override
    public boolean check(Event event) {
        if (filterId == null) {
            return true;
        }
        String expected = filterId.getSingle(event);
        if (expected == null || expected.isBlank()) {
            return true;
        }
        String actual = extractId(event);
        return actual != null && actual.equals(expected.trim());
    }

    private static @Nullable String extractId(Event event) {
        if (event instanceof PklLoadEvent e) {
            return e.getPklId();
        }
        if (event instanceof PklReloadEvent e) {
            return e.getPklId();
        }
        if (event instanceof PklErrorEvent e) {
            return e.getPklId();
        }
        return null;
    }

    @Override
    public String toString(@Nullable Event event, boolean debug) {
        return "pkl event" + (filterId != null ? " of " + filterId.toString(event, debug) : "");
    }
}
