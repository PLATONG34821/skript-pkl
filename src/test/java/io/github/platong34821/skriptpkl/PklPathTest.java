package io.github.platong34821.skriptpkl;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PklPathTest {

    private static final Map<String, Object> ROOT = Map.of(
            "items", Map.of(
                    "sword", Map.of("tags", List.of("melee", "starter")),
                    "essentials.fly", Map.of("name", "Fly"),
                    "Bob's Sword", Map.of("name", "Bob"),
                    "slot[1]", Map.of("name", "Slot"),
                    "", "empty key",
                    " spaced ", "spaced key",
                    "back\\slash", "backslash key"
            ),
            "a.b", "whole path first",
            "a", Map.of("b", "not reached"),
            "nothing", Collections.singletonMap("here", null)
    );

    @Test
    void readsRegularPaths() {
        assertEquals("melee", PklPath.find(ROOT, "items.sword.tags.0"));
        assertEquals("starter", PklPath.find(ROOT, "items.sword.tags[1]"));
        assertEquals("starter", PklPath.find(ROOT, "items[sword].tags[1]"));
        assertEquals("Fly", PklPath.find(ROOT, "items.\"essentials.fly\".name"));
        assertEquals("Fly", PklPath.find(ROOT, "items.'essentials.fly'.name"));
        assertEquals("Fly", PklPath.find(ROOT, "items.essentials\\.fly.name"));
        assertEquals("whole path first", PklPath.find(ROOT, "a.b"));
        assertNull(PklPath.find(ROOT, "nothing.here"));

        for (String missing : Arrays.asList("items.axe", "items.sword.tags.2", "items.sword.tags.-1",
                "items.sword.tags.x", "items.sword.tags.0.deeper", "nothing.here.deeper")) {
            assertSame(PklPath.MISSING, PklPath.find(ROOT, missing), missing);
        }
    }

    @Test
    void readsKeysThatContainSeparatorsOrQuotesWithoutQuotingThem() {
        assertEquals("Fly", PklPath.find(ROOT, "items.essentials.fly.name"));
        assertEquals("Bob", PklPath.find(ROOT, "items.Bob's Sword.name"));
        assertEquals("Slot", PklPath.find(ROOT, "items.slot[1].name"));
        assertEquals("backslash key", PklPath.find(ROOT, "items.back\\slash"));
    }

    @Test
    void missingPathsInDeepDataAreFoundOutQuickly() {
        Object node = "value";
        for (int depth = 0; depth < 60; depth++) {
            node = Map.of("a", node);
        }
        Object root = node;
        String path = "a.".repeat(59);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals("value", PklPath.find(root, path + "a"));
            assertSame(PklPath.MISSING, PklPath.find(root, path + "b"));
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void joinedPathsLeadBackToTheirKey() {
        Map<String, Object> items = (Map<String, Object>) ROOT.get("items");
        for (String key : items.keySet()) {
            String path = PklPath.join("items", key);
            assertSame(items.get(key), PklPath.find(ROOT, path), path);
        }
        assertEquals("items.sword", PklPath.join("items", "sword"));
        assertEquals("sword", PklPath.join("", "sword"));
        assertEquals("items.\"essentials.fly\"", PklPath.join("items", "essentials.fly"));
        assertEquals("items.\"say \\\"hi\\\"\"", PklPath.join("items", "say \"hi\""));
    }
}
