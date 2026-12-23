package com.watermelon0117.aicraft.client;

import com.google.gson.JsonParser;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

@EventBusSubscriber(modid = "aicraft", value = Dist.CLIENT)
public final class TokenUsageHud {
    private static Object connection;
    private static String remaining = "—";
    private static long receivedAt;

    public static void receive(IPayloadContext context, String payload) {
        var current = Minecraft.getInstance().getConnection();
        if (current == null || context.listener() != current || payload.length() > 64) return;
        try {
            var value = JsonParser.parseString(payload).getAsJsonObject().get("remaining");
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return;
            String text = value.getAsString();
            if (!text.matches("∞|—|<1%|(?:100|[1-9]?[0-9])%")) return;
            connection = current;
            remaining = text;
            receivedAt = Util.getMillis();
        } catch (RuntimeException ignored) {
            // Ignore malformed frames from other servers.
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        connection = null;
        remaining = "—";
    }

    private static int filledPixels(String value, int width) {
        return switch (value) {
            case "—", "0%" -> 0;
            case "∞", "100%" -> width;
            case "<1%" -> 1;
            default -> {
                int percent = Integer.parseInt(value, 0, value.length() - 1, 10);
                yield Math.clamp((width * percent + 50) / 100, 1, width - 1);
            }
        };
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (connection == null || connection != mc.getConnection() || mc.player == null || mc.level == null
                || mc.screen != null || mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()) return;
        String value = Util.getMillis() - receivedAt > 30_000 ? "—" : remaining;
        int color = switch (value) {
            case "—" -> 0xFFA8B2BE;
            case "0%" -> 0xFFFF9187;
            case "<1%" -> 0xFFFFCA72;
            default -> 0xFF81EDCC;
        };
        var g = event.getGuiGraphics();
        int right = 17 + mc.font.width("Токены") + mc.font.width("100%");
        int barY = 11 + mc.font.lineHeight;
        g.fill(5, 5, right, barY, 0x90101820);
        g.drawString(mc.font, "Токены", 9, 8, 0xFFD8E1EA);
        g.drawString(mc.font, value, right - 4 - mc.font.width(value), 8, color);
        g.fill(5, barY, right, barY + 2, 0xD03E4C57);
        int filled = filledPixels(value, right - 5);
        if (filled > 0) g.fill(5, barY, 5 + filled, barY + 2, color);
    }
}
