package io.github.platong34821.skriptpkl.elements;

import ch.njol.skript.Skript;
import ch.njol.skript.effects.Delay;
import ch.njol.skript.lang.Effect;
import ch.njol.skript.lang.TriggerItem;
import ch.njol.skript.variables.Variables;
import ch.njol.util.Kleenean;
import io.github.platong34821.skriptpkl.PklManager;
import io.github.platong34821.skriptpkl.SkriptPklPlugin;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.jetbrains.annotations.Nullable;

/**
 * An effect that evaluates Pkl right away or, with "asynchronously", off the main thread.
 * Works like Skript's AsyncEffect, except that all values are read before leaving the main thread, and that
 * 'last pkl error' is set to the result of this very effect right before the trigger continues.
 */
abstract class PklLoadEffect extends Effect {

    private boolean async;

    protected final void setAsync(boolean async) {
        this.async = async;
        if (async) {
            getParser().setHasDelayBefore(Kleenean.TRUE);
        }
    }

    protected final boolean isAsync() {
        return async;
    }

    /** Reads all values from the event and returns the operation to run with them. */
    protected abstract Runnable prepare(PklManager manager, Event event);

    @Override
    protected final void execute(Event event) {
        SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
        if (plugin != null) {
            prepare(plugin.getPklManager(), event).run();
        }
    }

    @Override
    protected final @Nullable TriggerItem walk(Event event) {
        SkriptPklPlugin plugin = SkriptPklPlugin.getInstance();
        if (!async || plugin == null) {
            return super.walk(event);
        }
        debug(event, true);
        Skript skript = Skript.getInstance();
        if (!skript.isEnabled()) {
            return null;
        }
        PklManager manager = plugin.getPklManager();
        Runnable operation = prepare(manager, event);
        Object locals = Variables.removeLocals(event);
        Bukkit.getScheduler().runTaskAsynchronously(skript, () -> {
            Delay.addDelayedEvent(event);
            String error = manager.runDetached(operation);
            if (!skript.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTask(skript, () -> {
                manager.setLastError(error);
                if (locals != null) {
                    Variables.setLocalVariables(event, locals);
                }
                if (getNext() != null) {
                    TriggerItem.walk(getNext(), event);
                }
                Variables.removeLocals(event);
            });
        });
        return null;
    }
}
