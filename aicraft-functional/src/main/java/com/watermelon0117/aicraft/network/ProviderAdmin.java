package com.watermelon0117.aicraft.network;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.commands.Commands;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Server-authorized forwarding only. Never log packet contents or provider replies. */
@EventBusSubscriber(modid="aicraft")
public final class ProviderAdmin implements CustomPacketPayload {
    private static final int MAX_BYTES = 16 * 1024;
    private static final String UNAVAILABLE = "{\"error\":\"unavailable\"}";
    private static final URI GATEWAY = URI.create("http://127.0.0.1:18085/v1/admin/providers");
    private static final Path TOKEN = Path.of("/opt/aicraft-engineer/build/subscription-image-token.txt");
    private static final long SESSION = TimeUnit.MINUTES.toNanos(10);
    private static final long COOLDOWN = TimeUnit.MILLISECONDS.toNanos(750);
    // Server thread only, tied to this particular player instance, not a UUID after reconnect.
    private static final WeakHashMap<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();

    private static final class Session {
        long openedAt;
        long lastRequest;
        boolean busy;
        boolean firstPacket = true;
    }

    private static final class Gateway {
        static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(3)).build();
    }

    static final Type<ProviderAdmin> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("aicraft", "provider_admin"));
    static final StreamCodec<RegistryFriendlyByteBuf, ProviderAdmin> STREAM_CODEC =
            StreamCodec.ofMember(ProviderAdmin::encode, ProviderAdmin::decode);

    private final String json;

    private ProviderAdmin(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_BYTES
                || json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("Invalid provider packet size");
        this.json = json;
    }

    @Override public Type<ProviderAdmin> type() { return TYPE; }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeByteArray(json.getBytes(StandardCharsets.UTF_8));
    }

    private static ProviderAdmin decode(RegistryFriendlyByteBuf buf) {
        return new ProviderAdmin(new String(buf.readByteArray(MAX_BYTES), StandardCharsets.UTF_8));
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("aicraftapi")
                // Only operators can see the command. Authorization of the actual
                // secret-management operation remains unchanged. Explain why a
                // setup cannot open the menu instead of hiding the command.
                .requires(source -> source.hasPermission(4))
                .executes(ctx -> {
                    var source = ctx.getSource();
                    var player = source.getPlayer();
                    if (!source.hasPermission(4)) return 0;
                    if (player == null) {
                        source.sendFailure(net.minecraft.network.chat.Component.literal("AICraft: /aicraftapi opens an in-game menu. Join as a level-4 operator."));
                        return 0;
                    }
                    if (!player.getServer().isDedicatedServer()) {
                        source.sendFailure(net.minecraft.network.chat.Component.literal("AICraft: API menu requires a dedicated server. See docs/INSTALL-SERVER.md."));
                        return 0;
                    }
                    if (!authorized(player)) {
                        source.sendFailure(net.minecraft.network.chat.Component.literal("AICraft: API menu requires online-mode=true, an authenticated encrypted connection and OP level 4. No API data was accessed."));
                        return 0;
                    }
                    if (!allowed(player)) {
                        source.sendFailure(net.minecraft.network.chat.Component.literal("AICraft: API menu unavailable. Reconnect using the same public.2+ mod version as the server."));
                        return 0;
                    }
                    if (!submit(player, true, null)) {
                        source.sendFailure(net.minecraft.network.chat.Component.literal("AICraft: API menu request is busy. Wait a moment and retry."));
                        return 0;
                    }
                    return 1;
                }));
    }

    private static boolean authorized(ServerPlayer player) {
        if (player == null || player.connection == null || !player.hasPermissions(4)) return false;
        var server = player.getServer();
        var connection = player.connection.getConnection();
        return server != null && server.isDedicatedServer() && server.usesAuthentication()
                && connection.isConnected() && connection.isEncrypted();
    }

    private static boolean allowed(ServerPlayer player) {
        return authorized(player) && player.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && NetworkRegistry.hasChannel(player.connection, TYPE.id());
    }

    /** Only a list request or ciphertext may cross the client/server boundary. */
    public static void send(String json) {
        try {
            var message = new ProviderAdmin(json);
            var body = envelope(message.json);
            if (body != null) PacketHandler.sendToServer(new ProviderAdmin(body.toString()));
        } catch (IOException | RuntimeException ignored) {
            // No exception details or packet bodies in the game log.
        }
    }

    void handle(IPayloadContext context) {
        if (context.flow() == PacketFlow.CLIENTBOUND) {
            Client.receive(context, json);
        } else if (context.player() instanceof ServerPlayer player && context.listener() == player.connection
                && allowed(player)) {
            submit(player, false, json);
        }
    }

    private static final class Client {
        static void receive(IPayloadContext context, String json) {
            var mc = net.minecraft.client.Minecraft.getInstance();
            var listener = mc.getConnection();
            if (listener == null || listener != context.listener() || mc.player == null
                    || !listener.getConnection().isEncrypted() || !mc.player.hasPermissions(4)) return;
            com.watermelon0117.aicraft.client.ProviderScreen.receive(json);
        }
    }

    // Build a fresh, flat envelope. Player-supplied identity is never forwarded.
    private static JsonObject envelope(String json) throws IOException {
        var seen = new HashSet<String>();
        String action = null;
        String ciphertext = null;
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name) || reader.peek() != JsonToken.STRING) return null;
                String value = reader.nextString();
                switch (name) {
                    case "action" -> action = value;
                    case "ciphertext" -> ciphertext = value;
                    case "actor" -> { }
                    default -> { return null; }
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) return null;
        }
        var body = new JsonObject();
        if ("update".equals(action)) {
            if (ciphertext == null || ciphertext.length() > 4096
                    || !ciphertext.matches("[A-Za-z0-9+/_-]{32,4096}={0,2}")) return null;
            body.addProperty("ciphertext", ciphertext);
        } else if (!"list".equals(action) || ciphertext != null) {
            return null;
        }
        body.addProperty("action", action);
        return body;
    }

    private static boolean submit(ServerPlayer player, boolean command, String json) {
        long now = System.nanoTime();
        Session session = SESSIONS.get(player);
        if (!command && session == null) return false;
        if (session != null && session.busy) return false;
        if (!command && now - session.openedAt >= SESSION) {
            SESSIONS.remove(player);
            PacketHandler.sendToPlayer(new ProviderAdmin(UNAVAILABLE), player);
            return false;
        }
        // The first save after opening may follow the list response immediately.
        if (session != null && now - session.lastRequest < COOLDOWN
                && (command || !session.firstPacket)) return false;
        Session current = command ? new Session() : session;
        if (command) {
            current.openedAt = now;
            SESSIONS.put(player, current);
        } else {
            current.firstPacket = false;
        }
        current.lastRequest = now;
        JsonObject body;
        try {
            body = command ? new JsonObject() : envelope(json);
            if (body == null) return false;
            if (command) body.addProperty("action", "list");
            body.addProperty("actor", player.getStringUUID());
        } catch (IOException | RuntimeException ignored) {
            return false;
        }

        var server = player.getServer();
        current.busy = true;
        CompletableFuture.supplyAsync(() -> request(body.toString()))
                .thenCompose(request -> Gateway.CLIENT.sendAsync(request, response -> {
                    long size = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                    if (response.statusCode() != 200 || size < 2 || size > MAX_BYTES
                            || response.headers().firstValue("Transfer-Encoding").isPresent())
                        throw new IllegalStateException("Gateway unavailable");
                    return HttpResponse.BodySubscribers.ofByteArray();
                }))
                .thenApply(response -> new String(response.body(), StandardCharsets.UTF_8))
                .orTimeout(15, TimeUnit.SECONDS)
                .exceptionally(error -> UNAVAILABLE)
                .thenAccept(reply -> server.execute(() -> {
                    current.busy = false;
                    if (SESSIONS.get(player) != current || !allowed(player)) return;
                    if (System.nanoTime() - current.openedAt >= SESSION) {
                        SESSIONS.remove(player);
                        PacketHandler.sendToPlayer(new ProviderAdmin(UNAVAILABLE), player);
                        return;
                    }
                    String result = reply.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES
                            ? reply : UNAVAILABLE;
                    PacketHandler.sendToPlayer(new ProviderAdmin(result), player);
                }));
        return true;
    }

    private static HttpRequest request(String json) {
        try (var input = Files.newInputStream(TOKEN, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(128);
            String token = new String(data, StandardCharsets.US_ASCII).strip();
            if (data.length >= 128 || !token.matches("[0-9a-f]{64}"))
                throw new IllegalStateException("Invalid gateway credential");
            return HttpRequest.newBuilder(GATEWAY).timeout(Duration.ofSeconds(10))
                    .header("Content-Type","application/json")
                    .header("Authorization","Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        } catch (IOException ignored) {
            throw new IllegalStateException("Gateway credential unavailable");
        }
    }
}
