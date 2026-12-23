package com.watermelon0117.aicraft.common;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Admission only. Never interrupts work or prevents collecting an existing result. */
public final class GenerationAllowance {
    public static final String MESSAGE = "Лимит токенов на генерацию исчерпан. Уже созданные предметы доступны.";
    private static final String DEFAULT_FILE = "/var/lib/aicraft-usage-public/remaining.json";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static long checkedAt = Long.MIN_VALUE;
    private static Set<String> blocked = Set.of();

    private GenerationAllowance() {}

    public static void require(ServerPlayer player) {
        if (exhausted(player)) throw new IllegalArgumentException(MESSAGE);
    }

    public static boolean exhausted(ServerPlayer player) {
        return player.getServer() != null && player.getServer().isDedicatedServer() && exhausted(player.getUUID());
    }

    // Independent of the client HUD channel. Refresh on demand at most once per second.
    static synchronized boolean exhausted(UUID player) {
        long now = Instant.now().getEpochSecond();
        if (now != checkedAt) {
            checkedAt = now;
            try {
                refresh(Path.of(System.getProperty("aicraft.usageFile", DEFAULT_FILE)), now);
            } catch (IOException | RuntimeException ignored) {
                // A failed refresh must not silently unlock a previously exhausted account.
            }
        }
        return blocked.contains(player.toString());
    }

    private static void refresh(Path file, long now) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        byte[] bytes;
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) return;
        var root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        long generated = number(root.get("generated_at"));
        if (generated < now - 300 || generated > now + 30) return;
        var next = new HashSet<String>();
        for (var entry : root.getAsJsonObject("players").entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            var row = entry.getValue().getAsJsonObject();
            long limit = number(row.get("limit"));
            if (limit >= 0 && number(row.get("used")) >= limit) next.add(entry.getKey());
        }
        blocked = next;
    }

    private static long number(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return -1;
        try {
            return Long.parseLong(value.getAsString());
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }
}
