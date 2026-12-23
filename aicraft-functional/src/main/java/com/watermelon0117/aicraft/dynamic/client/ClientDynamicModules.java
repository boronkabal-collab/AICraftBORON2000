package com.watermelon0117.aicraft.dynamic.client;

import com.google.gson.JsonObject;
import com.watermelon0117.aicraft.dynamic.DynamicModules;
import com.watermelon0117.aicraft.dynamic.LocalModuleBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Catalog and lifecycle are owned by the render thread. File work cannot activate modules. */
@EventBusSubscriber(modid="aicraft",value=Dist.CLIENT)
public final class ClientDynamicModules {
    private static final long FRAME_BUDGET_NS = 2_000_000L;
    private static final int MAX_IN_FLIGHT = 6;
    private static Session session;

    private record Loaded(DynamicClientMechanic mechanic, ClientModuleScope scope,
                          ClientModulePreparation.Ready prepared, JsonObject manifest) {
        void close(String supersededBy) {
            if (supersededBy != null) scope.closeSuperseded(supersededBy);
            else scope.close();
            try { mechanic.onUnload(); }
            catch (Exception | LinkageError | AssertionError error) {
                System.err.println("AICRAFT_CLIENT_UNLOAD " + error.getClass().getSimpleName());
            }
            prepared.release();
        }
    }

    private static final class Pending {
        final JsonObject manifest;
        CompletableFuture<ClientModulePreparation.Ready> future;

        Pending(JsonObject manifest) { this.manifest = manifest; }

        void discard() {
            // Cancellation alone would lose the loader if the worker has already started.
            if (future != null) future.thenAccept(ClientModulePreparation.Ready::release);
        }
    }

    private record Deferred(LocalModuleBridge.Message message, long expires) {}

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var server = mc.level == null ? null : mc.getSingleplayerServer();
        Path root = server == null ? RemoteClientModules.root() : DynamicModules.root(server);
        if (session != null && (!session.current(mc) || !session.root.equals(root))) stop();
        if (root == null) return;
        if (session == null) session = new Session(root, server, mc.getConnection());
        if (mc.player != null) session.tick(mc);
    }

    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (session != null && mc.player != null && session.current(mc)) session.frame(mc);
    }

    public static void stop() {
        var old = session;
        session = null;
        if (old != null) {
            old.pending.values().forEach(Pending::discard);
            for (var module : List.copyOf(old.active.values())) module.close(null);
            old.deferred.clear();
            LocalModuleBridge.clear();
        }
    }

    public static void fail(String target, Throwable error) {
        if (session == null) return;
        var failed = session.active.remove(target);
        if (failed == null) return;
        failed.close(null);
        session.receipt(failed.manifest, "client_runtime_error", error.toString());
    }

    private static final class Session {
        final Path root;
        final MinecraftServer server;
        final Object connection;
        final Map<String,Loaded> active = new HashMap<>();
        final Map<String,Pending> pending = new LinkedHashMap<>();
        final Map<String,JsonObject> desired = new HashMap<>();
        final Set<String> retry = new HashSet<>();
        final ArrayDeque<Deferred> deferred = new ArrayDeque<>();
        final Map<String,Integer> priority = new HashMap<>();
        final long start = System.nanoTime();
        List<JsonObject> lastCatalog;
        CompletableFuture<List<JsonObject>> scan;
        long ticks, lastChange, firstActivation, lastActivation, verifyNs, prepareNs, activateNs, slowestNs;
        int completed, failures;
        boolean logged, recovered, scanError;

        Session(Path root, MinecraftServer server, Object connection) {
            this.root = root;
            this.server = server;
            this.connection = connection;
            ClientModulePreparation.capabilities(root);
        }

        boolean current(Minecraft mc) {
            return mc.level != null && mc.getSingleplayerServer() == server && mc.getConnection() == connection;
        }

        void tick(Minecraft mc) {
            refresh(mc);
            if (server != null && ticks % 20 == 0 && scan == null)
                scan = ClientModulePreparation.localCatalog(root);
            if (!pending.isEmpty() && ticks % 5 == 0) prioritize(mc);

            for (var message : LocalModuleBridge.drain(mc.player.getUUID())) {
                if (deferred.size() == 256) deferred.removeFirst();
                deferred.addLast(new Deferred(message, ticks + 600));
            }
            for (int i = deferred.size(); i > 0; i--) {
                var item = deferred.removeFirst();
                var message = item.message;
                String target = message.target();
                var value = active.get(target);
                if (item.expires <= ticks) continue;
                if (pending.containsKey(target) || value == null && !desired.containsKey(target)) {
                    deferred.addLast(item);
                    if (pending.containsKey(target)) priority.put(target, 0);
                } else if (value != null) {
                    value.scope.guard(() -> {
                        try { value.mechanic.onServerMessage(message.channel(), message.data()); }
                        catch (Exception error) { throw new RuntimeException(error); }
                    });
                }
            }
            for (var value : List.copyOf(active.values())) value.scope.tick();
            ticks++;
            if (!logged && completed != 0 && pending.isEmpty() && ticks - lastChange >= 40) {
                logged = true;
                System.out.println("AICRAFT_CLIENT_SYNC attempts=" + completed + " failed=" + failures
                        + " first_ms=" + (firstActivation - start)/1_000_000
                        + " ready_ms=" + (lastActivation - start)/1_000_000
                        + " verify_sum_ms=" + verifyNs/1_000_000 + " prepare_sum_ms=" + prepareNs/1_000_000
                        + " activation_sum_ms=" + activateNs/1_000_000 + " activation_max_us=" + slowestNs/1_000);
            }
        }

        void refresh(Minecraft mc) {
            List<JsonObject> next;
            if (server == null) {
                next = RemoteClientModules.catalog();
                if (next == null || next == lastCatalog) return;
            } else {
                if (scan == null || !scan.isDone()) return;
                var result = scan;
                scan = null;
                try { next = result.join(); scanError = false; }
                catch (CompletionException error) {
                    if (!scanError) System.err.println("AICRAFT_CLIENT_CATALOG " + error.getCause().getClass().getSimpleName());
                    scanError = true;
                    return;
                }
            }
            lastCatalog = next;
            Set<String> wanted = new HashSet<>();
            boolean changed = false;
            for (var m : next) {
                if (server != null) {
                    try { com.watermelon0117.aicraft.dynamic.ReleaseSignatures.verify(m); }
                    catch (RuntimeException unapproved) { continue; }
                }
                if (!m.has("client_entry_class") || !m.get("client_entry_class").isJsonPrimitive()
                        || !m.has("target_key") || !m.get("target_key").isJsonPrimitive()
                        || !m.has("sha256") || !m.get("sha256").isJsonPrimitive()
                        || !m.has("version") || !m.get("version").isJsonPrimitive()
                        || m.has("disabled") && (!m.get("disabled").isJsonPrimitive() || m.get("disabled").getAsBoolean())) continue;
                String target = m.get("target_key").getAsString();
                if (!wanted.add(target)) continue;
                var previous = desired.put(target, m);
                if (!retry.remove(target) && m.equals(previous)) continue;
                var old = pending.remove(target);
                if (old != null) old.discard();
                var running = active.get(target);
                if (running == null || !m.equals(running.manifest)) pending.put(target, new Pending(m));
                changed = true;
            }
            for (var target : List.copyOf(desired.keySet())) {
                if (wanted.contains(target)) continue;
                desired.remove(target);
                retry.remove(target);
                deferred.removeIf(d -> target.equals(d.message.target()));
                var old = pending.remove(target);
                if (old != null) old.discard();
                var removed = active.remove(target);
                if (removed != null) removed.close(null);
            }
            if (changed) {
                lastChange = ticks;
                prioritize(mc);
                pump();
            }
        }

        void prioritize(Minecraft mc) {
            priority.clear();
            equipment(mc.player, 0);
            for (var item : deferred) priority.put(item.message.target(), 0);
            for (int i = 0; i < 9; i++) mark(mc.player.getInventory().getItem(i), 1);
            int nearby = 0;
            for (var player : mc.level.players()) {
                if (player == mc.player || mc.player.distanceToSqr(player) > 48 * 48) continue;
                equipment(player, 1);
                if (++nearby == 12) break;
            }
        }

        void equipment(Player player, int rank) {
            mark(player.getMainHandItem(), rank);
            mark(player.getOffhandItem(), rank);
            for (var stack : player.getArmorSlots()) mark(stack, rank);
        }

        void mark(ItemStack stack, int rank) {
            if (!stack.isEmpty()) priority.putIfAbsent(DynamicModules.targetKey(stack), rank);
        }

        String choose(boolean ready) {
            String best = null;
            int rank = Integer.MAX_VALUE;
            for (var entry : pending.entrySet()) {
                var future = entry.getValue().future;
                if (ready ? future == null || !future.isDone() : future != null) continue;
                int score = priority.getOrDefault(entry.getKey(), 2);
                if (score < rank) {
                    best = entry.getKey();
                    rank = score;
                    if (rank == 0) break;
                }
            }
            return best;
        }

        void pump() {
            int inFlight = 0;
            for (var task : pending.values()) if (task.future != null) inFlight++;
            while (inFlight++ < MAX_IN_FLIGHT) {
                String target = choose(false);
                if (target == null) return;
                Pending task = pending.get(target);
                var m = task.manifest;
                String sha = m.get("sha256").getAsString();
                Path file = server == null ? RemoteClientModules.artifact(sha) : root.resolve("cache").resolve(sha + ".jar");
                task.future = ClientModulePreparation.prepare(file, sha, m.get("client_entry_class").getAsString());
            }
        }

        void frame(Minecraft mc) {
            long deadline = System.nanoTime() + FRAME_BUDGET_NS;
            refresh(mc);
            // Never interrupt a Java callback. A single slow initializer can exceed this budget.
            for (int n = 0; n < 2 && !pending.isEmpty() && System.nanoTime() < deadline; n++) {
                if (server == null && lastCatalog != RemoteClientModules.catalog()) break;
                String target = choose(true);
                if (target == null) break;
                Pending task = pending.remove(target);
                long before = System.nanoTime();
                try {
                    var ready = task.future.join(); // choose(true) only selects completed futures
                    verifyNs += ready.verifyNs();
                    prepareNs += ready.prepareNs();
                    activate(mc, target, task.manifest, ready);
                    receipt(task.manifest, "client_loaded", "");
                } catch (CompletionException error) {
                    Throwable cause = error.getCause();
                    if (server == null && cause instanceof ClientModulePreparation.CacheMiss) {
                        retry.add(target);
                        if (!recovered) {
                            recovered = true;
                            RemoteClientModules.recover();
                        }
                    }
                    failures++;
                    receipt(task.manifest, "client_failed", cause.toString());
                } catch (Exception | LinkageError | AssertionError error) {
                    failures++;
                    receipt(task.manifest, "client_failed", error.toString());
                }
                lastActivation = System.nanoTime();
                long elapsed = lastActivation - before;
                if (completed++ == 0) firstActivation = before;
                activateNs += elapsed;
                slowestNs = Math.max(slowestNs, elapsed);
                if (session != this || !current(mc)) return;
                pump();
            }
        }

        void activate(Minecraft mc, String target, JsonObject m, ClientModulePreparation.Ready ready) throws Exception {
            String generation = m.get("sha256").getAsString().substring(0, 16) + "/" + m.get("version").getAsString();
            var scope = new ClientModuleScope(target, generation);
            DynamicClientMechanic mechanic = null;
            try {
                scope.captureManifest(m);
                scope.previewOwner(m.has("requester_uuid") ? m.get("requester_uuid").getAsString()
                        : server != null ? mc.player.getStringUUID() : "");
                mechanic = ready.constructor().newInstance(); // first point at which module initialization is allowed
                mechanic.onLoad(scope);
                var previous = active.get(target);
                if (previous != null) previous.scope.deactivate();
                try {
                    scope.activate();
                    active.put(target, new Loaded(mechanic, scope, ready, m));
                } catch (Throwable switchError) {
                    if (previous != null) previous.scope.reactivate();
                    throw switchError;
                }
                if (previous != null) previous.close(generation);
            } catch (Exception | LinkageError | AssertionError error) {
                scope.close();
                if (mechanic != null) try { mechanic.onUnload(); } catch (Exception | LinkageError | AssertionError ignored) {}
                ready.release();
                throw error;
            }
        }

        void receipt(JsonObject m, String status, String message) {
            try {
                var reply = m.deepCopy();
                reply.addProperty("status", status);
                reply.addProperty("message", message);
                reply.addProperty("client_pid", ProcessHandle.current().pid());
                reply.addProperty("updated_at", Instant.now().toString());
                if (server == null && session == this) RemoteClientModules.receipt(reply);
                ClientModulePreparation.receipt(root, m.get("module_id").getAsString(), reply.toString());
            } catch (Exception error) {
                System.err.println("AICRAFT_CLIENT_RECEIPT " + error.getClass().getSimpleName());
            }
        }
    }
}
