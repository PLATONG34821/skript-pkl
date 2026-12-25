package io.github.platong34821.skriptpkl;

import ch.njol.skript.Skript;
import ch.njol.skript.lang.parser.ParserInstance;
import io.github.platong34821.skriptpkl.elements.CondPklEmpty;
import io.github.platong34821.skriptpkl.elements.CondPklLoaded;
import io.github.platong34821.skriptpkl.elements.CondPklPathExists;
import io.github.platong34821.skriptpkl.elements.EffLoadPkl;
import io.github.platong34821.skriptpkl.elements.EffLoadPklDirectory;
import io.github.platong34821.skriptpkl.elements.EffUnloadPkl;
import io.github.platong34821.skriptpkl.elements.EffWatchPkl;
import io.github.platong34821.skriptpkl.elements.EvtPkl;
import io.github.platong34821.skriptpkl.elements.ExprLoadedPkls;
import io.github.platong34821.skriptpkl.elements.ExprPklError;
import io.github.platong34821.skriptpkl.elements.ExprPklKeys;
import io.github.platong34821.skriptpkl.elements.ExprPklRender;
import io.github.platong34821.skriptpkl.elements.ExprPklSize;
import io.github.platong34821.skriptpkl.elements.ExprPklType;
import io.github.platong34821.skriptpkl.elements.ExprPklValue;
import io.github.platong34821.skriptpkl.events.PklErrorEvent;
import io.github.platong34821.skriptpkl.events.PklLoadEvent;
import io.github.platong34821.skriptpkl.events.PklReloadEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.event.Event;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.skriptlang.skript.addon.SkriptAddon;
import org.skriptlang.skript.registration.SyntaxRegistry;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

public final class SkriptPklPlugin extends JavaPlugin implements TabExecutor {

    private static SkriptPklPlugin instance;
    private PklManager pklManager;
    private PklFileWatcher fileWatcher;
    private SkriptAddon addon;

    public static SkriptPklPlugin getInstance() {
        return instance;
    }

    public PklManager getPklManager() {
        return pklManager;
    }

    public PklFileWatcher getFileWatcher() {
        return fileWatcher;
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        PklConfig pklConfig = loadPklConfig();

        // The folder the server was started in. The world container is a different one with --world-container.
        Path serverRoot = Path.of("").toAbsolutePath().normalize();
        this.pklManager = new PklManager(serverRoot, getLogger(), pklConfig);
        PklFileWatcher watcher = new PklFileWatcher(this.pklManager, getLogger(), this::runNextTick);
        this.fileWatcher = watcher;

        this.pklManager.setListener(new PklManager.PklListener() {
            @Override
            public void onLoad(PklManager.LoadedPkl entry) {
                watcher.onEvaluated(entry.id());
                dispatchEvent(new PklLoadEvent(entry.id(), entry.sourcePath()), null);
            }

            @Override
            public void onReload(PklManager.LoadedPkl entry, boolean fromWatcher) {
                watcher.onEvaluated(entry.id());
                dispatchEvent(new PklReloadEvent(entry.id(), entry.sourcePath(), fromWatcher), null);
            }

            @Override
            public void onError(String id, String error) {
                dispatchEvent(new PklErrorEvent(id, error), error);
            }
        });

        if (!getServer().getPluginManager().isPluginEnabled("Skript")) {
            getLogger().severe("Skript is not enabled! Disabling skript-pkl.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.addon = Skript.instance().registerAddon(SkriptPklPlugin.class, "skript-pkl");
        SyntaxRegistry registry = this.addon.syntaxRegistry();
        EffLoadPkl.register(registry);
        EffLoadPklDirectory.register(registry);
        EffUnloadPkl.register(registry);
        EffWatchPkl.register(registry);
        ExprPklValue.register(registry);
        ExprPklKeys.register(registry);
        ExprPklSize.register(registry);
        ExprPklType.register(registry);
        ExprPklRender.register(registry);
        ExprLoadedPkls.register(registry);
        ExprPklError.register(registry);
        CondPklLoaded.register(registry);
        CondPklPathExists.register(registry);
        CondPklEmpty.register(registry);
        EvtPkl.register(this.addon);

        PluginCommand cmd = getCommand("skriptpkl");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }

        getLogger().info("skript-pkl v" + getPluginMeta().getVersion() + " enabled (Apple Pkl 0.33.1).");
    }

    @Override
    public void onDisable() {
        if (fileWatcher != null) {
            fileWatcher.close();
            fileWatcher = null;
        }
        if (pklManager != null) {
            pklManager.setListener(null);
            pklManager.unloadAll();
        }
        instance = null;
    }

    private PklConfig loadPklConfig() {
        reloadConfig();
        return new PklConfig(
                getConfig().getDouble("evaluation-timeout-seconds", 10),
                getConfig().getBoolean("restrict-to-server-root", true),
                getConfig().getBoolean("allow-network-imports", false),
                getConfig().getLong("watch-debounce-ms", 250L)
        );
    }

    /** Calls an event on the main thread. The triggers it runs see {@code error} as the last Pkl error. */
    private void dispatchEvent(Event event, @Nullable String error) {
        Runnable call = () -> pklManager.withLastError(error, () -> getServer().getPluginManager().callEvent(event));
        // While scripts are being loaded, "on load" runs before the triggers below it exist.
        if (isEnabled() && getServer().isPrimaryThread() && !ParserInstance.get().isActive()) {
            call.run();
        } else {
            runNextTick(call);
        }
    }

    private void runNextTick(Runnable task) {
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (IllegalPluginAccessException ignored) {
            // The plugin has been disabled, nobody is waiting for this any more.
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("list")) {
            var ids = new TreeSet<>(pklManager.getLoadedIds());
            int loadedCount = ids.size();
            ids.addAll(fileWatcher.getWatchedIds()); // a watched file can still be waiting for its first good load
            if (ids.isEmpty()) {
                sender.sendMessage(Component.text("[skript-pkl] No Pkl modules currently loaded.", NamedTextColor.GRAY));
                return true;
            }
            sender.sendMessage(Component.text("[skript-pkl] Loaded Pkl modules (" + loadedCount + "):", NamedTextColor.AQUA));
            for (String id : ids) {
                PklManager.LoadedPkl entry = pklManager.getLoaded(id);
                if (entry != null) {
                    String src = entry.sourcePath() != null ? entry.sourcePath().toString() : "(inline text)";
                    String watchTag = fileWatcher.isWatching(id) ? " [watching]" : "";
                    sender.sendMessage(Component.text(
                            " - " + id + " (" + entry.root().size() + " keys)" + watchTag + " -> " + src,
                            NamedTextColor.WHITE
                    ));
                } else {
                    sender.sendMessage(Component.text(
                            " - " + id + " (not loaded, waiting for its file to be fixed) [watching]",
                            NamedTextColor.YELLOW
                    ));
                }
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        String id = joinId(args);
        if (sub.equals("info")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /" + label + " info <id>", NamedTextColor.RED));
                return true;
            }
            PklManager.LoadedPkl entry = pklManager.getLoaded(id);
            if (entry == null) {
                sender.sendMessage(Component.text("[skript-pkl] Pkl '" + id + "' is not loaded.", NamedTextColor.YELLOW));
                return true;
            }
            String src = entry.sourcePath() != null ? entry.sourcePath().toString() : "(inline text)";
            sender.sendMessage(Component.text("[skript-pkl] Info for '" + entry.id() + "':", NamedTextColor.AQUA));
            sender.sendMessage(Component.text(" Source: " + src, NamedTextColor.WHITE));
            sender.sendMessage(Component.text(" Watching: " + (fileWatcher.isWatching(entry.id()) ? "yes" : "no"), NamedTextColor.GRAY));
            sender.sendMessage(Component.text(" Top keys: " + String.join(", ", entry.root().keySet()), NamedTextColor.GRAY));
            if (!entry.externalProperties().isEmpty()) {
                sender.sendMessage(Component.text(" External props: " + entry.externalProperties(), NamedTextColor.GRAY));
            }
            if (!entry.environmentVariables().isEmpty()) {
                sender.sendMessage(Component.text(" Env vars: " + entry.environmentVariables().keySet(), NamedTextColor.GRAY));
            }
            return true;
        }

        if (sub.equals("reload")) {
            if (args.length < 2 || id.equalsIgnoreCase("all")) {
                int total = (int) pklManager.getLoadedIds().stream()
                        .map(pklManager::getLoaded)
                        .filter(e -> e != null && e.sourcePath() != null)
                        .count();
                int ok = pklManager.reloadAll();
                sender.sendMessage(Component.text("[skript-pkl] Reloaded " + ok + "/" + total + " Pkl module(s).",
                        ok == total ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
                if (ok < total && pklManager.getLastError() != null) {
                    sender.sendMessage(Component.text(pklManager.getLastError(), NamedTextColor.RED));
                }
                return true;
            }
            if (pklManager.reload(id)) {
                sender.sendMessage(Component.text("[skript-pkl] Reloaded Pkl '" + id + "'.", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("[skript-pkl] " + pklManager.getLastError(), NamedTextColor.RED));
            }
            return true;
        }

        if (sub.equals("unload")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /" + label + " unload <id|all>", NamedTextColor.RED));
                return true;
            }
            if (id.equalsIgnoreCase("all")) {
                int count = pklManager.getLoadedIds().size();
                fileWatcher.unwatchAll();
                pklManager.unloadAll();
                sender.sendMessage(Component.text("[skript-pkl] Unloaded " + count + " Pkl module(s).", NamedTextColor.GREEN));
                return true;
            }
            fileWatcher.unwatch(id);
            if (pklManager.unload(id)) {
                sender.sendMessage(Component.text("[skript-pkl] Unloaded Pkl '" + id + "'.", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("[skript-pkl] Pkl '" + id + "' is not loaded.", NamedTextColor.YELLOW));
            }
            return true;
        }

        if (sub.equals("watch")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /" + label + " watch <id>", NamedTextColor.RED));
                return true;
            }
            if (fileWatcher.watch(id)) {
                sender.sendMessage(Component.text("[skript-pkl] Watching Pkl '" + id + "' for changes.", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("[skript-pkl] Cannot watch Pkl '" + id + "': it was not loaded from a file.", NamedTextColor.YELLOW));
            }
            return true;
        }

        if (sub.equals("unwatch")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /" + label + " unwatch <id|all>", NamedTextColor.RED));
                return true;
            }
            if (id.equalsIgnoreCase("all")) {
                int count = fileWatcher.getWatchedIds().size();
                fileWatcher.unwatchAll();
                sender.sendMessage(Component.text("[skript-pkl] Stopped watching " + count + " Pkl module(s).", NamedTextColor.GREEN));
                return true;
            }
            if (fileWatcher.unwatch(id)) {
                sender.sendMessage(Component.text("[skript-pkl] Stopped watching Pkl '" + id + "'.", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("[skript-pkl] Pkl '" + id + "' is not being watched.", NamedTextColor.YELLOW));
            }
            return true;
        }

        if (sub.equals("config")) {
            PklConfig updated = loadPklConfig();
            pklManager.setConfig(updated);
            sender.sendMessage(Component.text(
                    "[skript-pkl] Config reloaded (timeout="
                            + BigDecimal.valueOf(updated.evaluationTimeoutSeconds()).stripTrailingZeros().toPlainString()
                            + "s, restrictRoot=" + updated.restrictToServerRoot()
                            + ", allowNetwork=" + updated.allowNetworkImports()
                            + ", watchDebounce=" + updated.watchDebounceMs() + "ms).",
                    NamedTextColor.GREEN
            ));
            return true;
        }

        sender.sendMessage(Component.text("Usage: /" + label + " <list|info|reload|unload|watch|unwatch|config> [id|all]", NamedTextColor.YELLOW));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return filterPrefix(List.of("list", "info", "reload", "unload", "watch", "unwatch", "config"), args[0]);
        }
        if (args.length >= 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("reload") || sub.equals("unload")) {
                List<String> options = new ArrayList<>();
                options.add("all");
                options.addAll(pklManager.getLoadedIds());
                Collections.sort(options);
                return completeId(options, args);
            }
            if (sub.equals("info") || sub.equals("watch")) {
                List<String> options = new ArrayList<>(pklManager.getLoadedIds());
                Collections.sort(options);
                return completeId(options, args);
            }
            if (sub.equals("unwatch")) {
                List<String> options = new ArrayList<>();
                options.add("all");
                options.addAll(fileWatcher.getWatchedIds());
                Collections.sort(options);
                return completeId(options, args);
            }
        }
        return Collections.emptyList();
    }

    /** Ids can contain spaces, so everything after the subcommand is one id. */
    private static String joinId(String[] args) {
        return String.join(" ", Arrays.copyOfRange(args, 1, args.length));
    }

    /** A completion replaces only the last word, so the words before it are left out of the suggestions. */
    private static List<String> completeId(List<String> options, String[] args) {
        String typed = joinId(args);
        int lastWord = typed.lastIndexOf(' ') + 1;
        return filterPrefix(options, typed).stream().map(option -> option.substring(lastWord)).toList();
    }

    private static List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String opt : options) {
            if (opt.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(opt);
            }
        }
        return matches;
    }
}
