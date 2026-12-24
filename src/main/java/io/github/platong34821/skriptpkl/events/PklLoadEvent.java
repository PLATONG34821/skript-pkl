package io.github.platong34821.skriptpkl.events;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

public class PklLoadEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String pklId;
    private final @Nullable Path sourcePath;

    public PklLoadEvent(String pklId, @Nullable Path sourcePath) {
        this.pklId = pklId;
        this.sourcePath = sourcePath;
    }

    public String getPklId() {
        return pklId;
    }

    public @Nullable Path getSourcePath() {
        return sourcePath;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
