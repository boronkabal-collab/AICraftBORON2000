package com.watermelon0117.aicraft.dynamic.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.watermelon0117.aicraft.client.EngineeringPlayerList;
import com.watermelon0117.aicraft.dynamic.LocalModuleBridge;
import com.watermelon0117.aicraft.network.DynamicWirePacket;
import com.watermelon0117.aicraft.network.PacketHandler;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

/** Network callbacks run on the game thread. Files and catalog frames use a serial worker. */
public final class RemoteClientModules {
    private static Object connection;
    private static Session session;

    private static final class Session {
        final Object owner;
        final Path root;
        final RemoteModuleCache cache;
        // A bounded queue also limits the amount of unparsed network data retained.
        final ThreadPoolExecutor io = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(512), job -> {
                    var thread = new Thread(job, "AICraft module transfer");
                    thread.setDaemon(true);
                    return thread;
                });
        volatile boolean paused;
        boolean retried;

        Session(Object owner, Path game, String host) {
            this.owner = owner;
            root = game.resolve("aicraft/remote-sessions").resolve(UUID.randomUUID().toString());
            cache = new RemoteModuleCache(game, host);
            io.allowCoreThreadTimeOut(true);
        }

        boolean current() {
            return this == session && owner == Minecraft.getInstance().getConnection();
        }

        void start(boolean cold) {
            io.execute(() -> {
                try {
                    String hello = cache.hello(cold).toString();
                    Minecraft.getInstance().execute(() -> {
                        if (!current()) return;
                        paused = false;
                        PacketHandler.sendToServer(new DynamicWirePacket("hello", hello));
                    });
                } catch (Exception failure) {
                    if (!io.isShutdown()) System.err.println("AICRAFT_CACHE_INIT " + failure.getClass().getSimpleName());
                }
            });
        }

        void retry() {
            if (!current()) return;
            paused = true;
            io.getQueue().clear();
            if (retried) {
                System.err.println("AICRAFT_CATALOG_RETRY_EXHAUSTED");
                return;
            }
            retried = true;
            start(true);
        }

        void frame(String kind, String text) {
            if (paused) return;
            try {
                io.execute(() -> {
                    if (paused || io.isShutdown()) return;
                    try {
                        cache.accept(kind, text);
                    } catch (Exception failure) {
                        if (io.isShutdown() || paused) return;
                        paused = true;
                        System.err.println("AICRAFT_CATALOG_RETRY " + failure.getClass().getSimpleName());
                        Minecraft.getInstance().execute(this::retry);
                    }
                });
            } catch (RejectedExecutionException overflow) {
                retry();
            }
        }
    }

    public static Path root() {
        var mc = Minecraft.getInstance();
        var current = mc.level == null || mc.getSingleplayerServer() != null ? null : mc.getConnection();
        if (connection != current) {
            if (session != null) session.io.shutdownNow();
            session = null;
            connection = current;
            var server = mc.getCurrentServer();
            if (current != null && server != null && trusted(server.ip)) {
                session = new Session(current, mc.gameDirectory.toPath(), server.ip);
                session.start(false);
            }
        }
        return session == null ? null : session.root;
    }

    static List<JsonObject> catalog() { return session == null ? null : session.cache.catalog(); }
    static Path artifact(String sha) { return session.cache.artifact(sha); }
    static void recover() { if (session != null && !session.paused) session.retry(); }

    private static boolean trusted(String address) {
        if (address == null || address.isBlank()) return false;
        String allowed = System.getProperty("aicraft.trustedModuleServers", "");
        return Arrays.stream(allowed.split(",")).map(String::strip).anyMatch(address::equalsIgnoreCase);
    }

    public static void receive(IPayloadContext context, String kind, String text) {
        if (context.listener() != Minecraft.getInstance().getConnection()) return;
        receive(kind, text);
    }

    public static void receive(String kind, String text) {
        if (root() == null) return;
        try {
            switch (kind) {
                case "chunk", "catalog_begin", "catalog_entry", "catalog_end" -> session.frame(kind, text);
                case "request_text" -> EngineeringPlayerList.showRequestText(JsonParser.parseString(text).getAsJsonObject());
                case "engineering_status" -> EngineeringPlayerList.receive(JsonParser.parseString(text).getAsJsonObject());
                case "message" -> {
                    var player = Minecraft.getInstance().player;
                    if (player == null) return;
                    var data = JsonParser.parseString(text).getAsJsonObject();
                    LocalModuleBridge.send(player.getUUID(), data.get("target").getAsString(),
                            data.get("channel").getAsString(), data.getAsJsonObject("data"));
                }
            }
        } catch (Exception failure) {
            System.err.println("AICRAFT_REMOTE_CLIENT " + failure.getClass().getSimpleName());
        }
    }

    public static void receipt(JsonObject reply) {
        if (root() != null) PacketHandler.sendToServer(new DynamicWirePacket("receipt", reply.toString()));
    }
}
