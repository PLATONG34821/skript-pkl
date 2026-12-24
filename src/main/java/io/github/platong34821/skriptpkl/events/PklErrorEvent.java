package io.github.platong34821.skriptpkl.events;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class PklErrorEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final @Nullable String pklId;
    private final String errorMessage;

    public PklErrorEvent(@Nullable String pklId, String errorMessage) {
        this.pklId = pklId;
        this.errorMessage = errorMessage;
    }

    public @Nullable String getPklId() {
        return pklId;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
