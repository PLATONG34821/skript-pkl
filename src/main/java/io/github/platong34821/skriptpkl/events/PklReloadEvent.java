package io.github.platong34821.skriptpkl.events;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

public class PklReloadEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String pklId;
    private final @Nullable Path sourcePath;
    private final boolean fromWatcher;

    public PklReloadEvent(String pklId, @Nullable Path sourcePath, boolean fromWatcher) {
        this.pklId = pklId;
        this.sourcePath = sourcePath;
        this.fromWatcher = fromWatcher;
    }

    public String getPklId() {
        return pklId;
    }

    public @Nullable Path getSourcePath() {
        return sourcePath;
    }

    public boolean isFromWatcher() {
        return fromWatcher;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
