package io.github.platong34821.skriptpkl;

import java.time.Duration;

/**
 * Runtime evaluation, sandbox, and file-watcher settings for skript-pkl.
 */
public record PklConfig(
        double evaluationTimeoutSeconds,
        boolean restrictToServerRoot,
        boolean allowNetworkImports,
        long watchDebounceMs
) {
    public static final PklConfig DEFAULT = new PklConfig(10, true, false, 250L);

    public PklConfig {
        if (!(evaluationTimeoutSeconds > 0)) { // written this way round so that NaN counts as "no limit" too
            evaluationTimeoutSeconds = 0;
        }
        if (watchDebounceMs < 50) {
            watchDebounceMs = 50;
        }
    }

    /** The time limit for one evaluation, or null when there is none. */
    public Duration evaluationTimeout() {
        return evaluationTimeoutSeconds == 0
                ? null
                : Duration.ofMillis(Math.max(1L, Math.round(evaluationTimeoutSeconds * 1000)));
    }
}
