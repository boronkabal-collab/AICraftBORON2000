package com.watermelon0117.aicraft.common;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.watermelon0117.aicraft.network.DynamicWirePacket;
import com.watermelon0117.aicraft.network.PacketHandler;
import net.minecraft.Util;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Publishes only the recipient's own display value. All file access runs off the game thread. */
@EventBusSubscriber(modid = "aicraft", value = Dist.DEDICATED_SERVER)
public final class TokenUsageSync {
    private static final String DEFAULT_FILE = "/var/lib/aicraft-usage-public/remaining.json";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static CompletableFuture<Void> update = CompletableFuture.completedFuture(null);

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 100 != 0 || !update.isDone()) return;
        var online = server.getPlayerList().getPlayers().stream()
                .filter(p -> p.connection.hasChannel(DynamicWirePacket.TYPE))
                .map(ServerPlayer::getUUID).toList();
        if (online.isEmpty()) return;

        update = CompletableFuture.supplyAsync(() -> read(online), Util.ioPool())
                .thenAcceptAsync(values -> {
                    for (var id : online) {
                        var player = server.getPlayerList().getPlayer(id);
                        if (player == null || !player.connection.hasChannel(DynamicWirePacket.TYPE)) continue;
                        var data = new JsonObject();
                        data.addProperty("remaining", values.getOrDefault(id, "—"));
                        PacketHandler.sendToPlayer(new DynamicWirePacket("token_usage", data.toString()), player);
                    }
                }, server);
    }

    static Map<UUID, String> read(List<UUID> online) {
        try {
            Path file = Path.of(System.getProperty("aicraft.usageFile", DEFAULT_FILE));
            if (!Files.isRegularFile(file)) return Map.of();
            byte[] bytes;
            try (var stream = Files.newInputStream(file)) {
                bytes = stream.readNBytes(MAX_BYTES + 1);
            }
            if (bytes.length > MAX_BYTES) return Map.of();
            var root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            long generated = number(root.get("generated_at"));
            long now = Instant.now().getEpochSecond();
            if (generated < now - 300 || generated > now + 30) return Map.of();
            var players = root.getAsJsonObject("players");
            var values = new HashMap<UUID, String>();
            for (var id : online) values.put(id, remaining(players.get(id.toString())));
            return values;
        } catch (IOException | RuntimeException invalidSnapshot) {
            return Map.of();
        }
    }

    private static long number(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return -1;
        return Long.parseLong(value.getAsString());
    }

    static String remaining(JsonElement entry) {
        if (entry == null || !entry.isJsonObject()) return "—";
        try {
            var row = entry.getAsJsonObject();
            long used = number(row.get("used"));
            if (used < 0 || !row.has("limit")) return "—";
            if (row.get("limit").isJsonNull()) return "∞";
            long limit = number(row.get("limit"));
            if (limit < 0) return "—";
            if (used >= limit) return "0%";
            if (used == 0) return "100%";
            int percent = (int) (100.0 * (limit - used) / limit);
            return percent < 1 ? "<1%" : Math.min(percent, 99) + "%";
        } catch (NumberFormatException invalidRow) {
            return "—";
        }
    }
}
