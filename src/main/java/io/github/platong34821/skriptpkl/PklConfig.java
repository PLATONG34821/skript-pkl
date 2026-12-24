package io.github.platong34821.skriptpkl;

/**
 * Runtime evaluation, sandbox, and file-watcher settings for skript-pkl.
 */
public record PklConfig(
        long evaluationTimeoutSeconds,
        boolean restrictToServerRoot,
        boolean allowNetworkImports,
        long watchDebounceMs
) {
    public static final PklConfig DEFAULT = new PklConfig(10L, true, false, 250L);

    public PklConfig {
        if (evaluationTimeoutSeconds < 0) {
            evaluationTimeoutSeconds = 0;
        }
        if (watchDebounceMs < 50) {
            watchDebounceMs = 50;
        }
    }
}
