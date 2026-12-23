package com.watermelon0117.aicraft.dynamic;

import com.google.gson.*;
import com.watermelon0117.aicraft.dynamic.RemoteCatalog.Entry;
import com.watermelon0117.aicraft.network.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Server-authoritative artifact delivery and player-authenticated module messages. */
@EventBusSubscriber(modid="aicraft")
public final class RemoteModules {
    private static final DynamicWirePacket BEGIN = new DynamicWirePacket("catalog_begin", "{}");
    private static final DynamicWirePacket BEGIN_V1 = new DynamicWirePacket("catalog_begin", "{\"cache_v\":1}");
    private static final DynamicWirePacket END = new DynamicWirePacket("catalog_end", "{}");
    private static final Map<UUID, Session> sessions = new HashMap<>();
    private static MinecraftServer owner;
    private static RemoteCatalog catalog;
    private static CompletableFuture<List<Entry>> scanning;
    private static boolean scanningTests;
    private static View regular, fixture;
    private static int first;

    private record View(List<Entry> entries, Map<String, Entry> byId) {
        static View choose(List<Entry> checked, boolean bot, View previous) {
            var chosen = new LinkedHashMap<String, Entry>();
            for (Entry entry : checked) {
                if ((!entry.test() || bot) && entry.approved()) chosen.put(entry.target(), entry);
            }
            List<Entry> entries = chosen.values().stream().limit(RemoteCatalog.LIMIT).toList();
            if (previous != null && previous.entries.equals(entries)) return previous;
            Map<String, Entry> byId = new HashMap<>();
            for (Entry entry : entries) byId.put(entry.id(), entry);
            return new View(entries, byId);
        }
    }

    private static final class Session {
        final Object connection;
        final LinkedHashSet<String> known = new LinkedHashSet<>();
        final Map<String, Entry> offered = new HashMap<>();
        final Map<String, String> responses = new HashMap<>();
        boolean modern;
        int hellos, lastHello, messages, receipts;
        View sent;
        Transfer transfer;

        Session(ServerPlayer player) { connection = player.connection; }

        void hello(JsonObject data, int tick) {
            // Permit one immediate cache-repair handshake, even during a transfer.
            // Further repeats cannot continuously reset delivery for this connection.
            if (hellos >= 2 && tick - lastHello < 200) return;
            hellos++;
            lastHello = tick;
            sent = null;
            transfer = null;
            known.clear();
            offered.clear();
            responses.clear();
            modern = data.has("cache_v") && "1".equals(data.get("cache_v").toString());
            if (!modern || !data.has("known") || !data.get("known").isJsonArray()) return;
            var list = data.getAsJsonArray("known");
            if (list.size() > RemoteCatalog.LIMIT) return;
            for (JsonElement element : list) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) continue;
                String value = element.getAsString();
                if (RemoteCatalog.SHA.matcher(value).matches()) known.add(value);
                else if (value.length() == 43) {
                    try {
                        byte[] digest = Base64.getDecoder().decode(value);
                        if (digest.length == 32) known.add(HexFormat.of().formatHex(digest));
                    } catch (IllegalArgumentException ignored) {}
                }
            }
        }

        void receipt(UUID player, JsonObject data) {
            String id = data.get("module_id").getAsString();
            Entry entry = offered.get(id);
            if (entry == null || !entry.approved()) return;
            for (String key : List.of("sha256","target_key","request_id","version","client_entry_class","test_run_id"))
                if (!Objects.equals(data.get(key), entry.manifest().get(key))) return;
            String status = data.get("status").getAsString();
            if (!Set.of("client_loaded","client_failed","client_runtime_error").contains(status)) return;
            // Each offered version can acknowledge once and report one later
            // runtime fault. A large catalog does not consume the message budget.
            String prior = responses.get(id);
            if (prior != null && !("client_loaded".equals(prior) && "client_runtime_error".equals(status))) return;
            JsonObject receipt = entry.manifest().deepCopy();
            if (entry.requester() != null) receipt.addProperty("requester_uuid", entry.requester());
            receipt.addProperty("status", status);
            for (String field : List.of("message","client_pid","updated_at")) {
                JsonElement value = data.get(field);
                if (value != null && value.isJsonPrimitive() && value.getAsString().length() <= 2048) receipt.add(field, value);
            }
            receipt.addProperty("player_uuid", player.toString());
            receipt.addProperty("received_at", java.time.Instant.now().toString());
            catalog.receipt(player, id, receipt.toString());
            responses.put(id, status);
            if (status.equals("client_loaded")) {
                if (known.size() >= RemoteCatalog.LIMIT && !known.contains(entry.sha())) known.removeFirst();
                known.add(entry.sha());
            } else known.remove(entry.sha());
        }
    }

    private static final class Budget {
        int chunks = 24, control = 128;
    }

    /** Legacy clients need all chunks before BEGIN. Cache-aware clients receive
     * each entry immediately after its bytes. Nothing is enqueued per player. */
    private static final class Transfer {
        final View view;
        final List<Entry> order;
        int stage, index, offset;
        Transfer(View view, ServerPlayer player, Session session) {
            this.view = view;
            stage = session.modern ? 1 : 0;
            if (session.modern && session.sent == null) {
                var priority = new LinkedHashSet<String>();
                priority.add(DynamicModules.targetKey(player.getMainHandItem()));
                priority.add(DynamicModules.targetKey(player.getOffhandItem()));
                for (var item : player.getArmorSlots()) priority.add(DynamicModules.targetKey(item));
                priority.remove("");
                // At most six lookups and one stable pass, once per login.
                var equipped = new LinkedHashMap<String, Entry>();
                for (Entry entry : view.entries) if (priority.contains(entry.target())) equipped.put(entry.target(), entry);
                var selected = new ArrayList<Entry>(view.entries.size());
                for (String target : priority) if (equipped.containsKey(target)) selected.add(equipped.get(target));
                for (Entry entry : view.entries) if (!equipped.containsKey(entry.target())) selected.add(entry);
                order = selected;
            } else order = view.entries;
        }

        boolean pump(ServerPlayer player, Session session, View current, Budget budget) {
            int chunks = 0, control = 0;
            while (control < 5 && budget.control > 0) {
                if (stage == 1) {
                    PacketHandler.sendToPlayer(session.modern ? BEGIN_V1 : BEGIN, player);
                    stage = 2;
                    control++;
                    budget.control--;
                    continue;
                }
                if (index == order.size()) {
                    if (stage == 0) { stage = 1; index = 0; continue; }
                    PacketHandler.sendToPlayer(END, player);
                    budget.control--;
                    session.offered.keySet().retainAll(view.byId.keySet());
                    session.responses.keySet().retainAll(view.byId.keySet());
                    return true;
                }
                Entry entry = order.get(index);
                // Complete a superseded catalog, but never transmit withdrawn
                // code. Follow it with the most recent catalog on the next tick.
                if (entry.equals(current.byId.get(entry.id())) && entry.approved()) {
                    if ((stage == 0 || session.modern) && offset < entry.size() && !session.known.contains(entry.sha())) {
                        if (chunks == 2 || budget.chunks == 0) return false;
                        DynamicWirePacket packet = catalog.chunk(entry, offset);
                        if (packet == null) return false;
                        PacketHandler.sendToPlayer(packet, player);
                        offset += RemoteCatalog.CHUNK;
                        chunks++;
                        budget.chunks--;
                        continue;
                    }
                    if (stage == 2) {
                        PacketHandler.sendToPlayer(entry.packet(), player);
                        Entry prior = session.offered.put(entry.id(), entry);
                        if (!entry.equals(prior)) session.responses.remove(entry.id());
                        control++;
                        budget.control--;
                    }
                }
                index++;
                offset = 0;
            }
            return false;
        }
    }

    private static Session session(ServerPlayer p) {
        Session s = sessions.get(p.getUUID());
        return s != null && s.connection == p.connection ? s : null;
    }

    public static boolean ready(ServerPlayer p) { return session(p) != null; }
    public static void send(ServerPlayer p, String kind, JsonObject data) {
        PacketHandler.sendToPlayer(new DynamicWirePacket(kind, data.toString()), p);
    }
    public static void message(ServerPlayer p, String target, String channel, JsonObject data) {
        if (!ready(p)) return;
        LocalModuleBridge.validate(channel, data);
        JsonObject obj = new JsonObject();
        obj.addProperty("target", target);
        obj.addProperty("channel", channel);
        obj.add("data", data);
        send(p, "message", obj);
    }

    public static void receive(ServerPlayer player, String kind, String payload) {
        MinecraftServer server = player.getServer();
        if (server == null || !server.isDedicatedServer() || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        bind(server);
        Session s = session(player);
        if (s == null && !kind.equals("hello")) return;
        if (s != null && (kind.equals("receipt") ? ++s.receipts > 2 * RemoteCatalog.LIMIT : ++s.messages > 120)) return;
        try {
            var data = JsonParser.parseString(payload).getAsJsonObject();
            if (kind.equals("hello")) {
                if (s == null) {
                    s = new Session(player);
                    sessions.put(player.getUUID(), s);
                    if (FixtureServerDriver.BOT.equals(player.getUUID())) fixture = null;
                }
                s.hello(data, server.getTickCount());
            } else if (kind.equals("message")) {
                DynamicModules.clientMessage(server, player.getUUID(), data.get("target").getAsString(),
                        data.get("channel").getAsString(), data.getAsJsonObject("data"));
            } else if (kind.equals("receipt")) s.receipt(player.getUUID(), data);
        } catch (Exception e) { System.err.println("AICRAFT_REMOTE_INPUT " + e.getClass().getSimpleName()); }
    }

    private static void bind(MinecraftServer server) {
        if (server == owner) return;
        sessions.clear();
        if (catalog != null) catalog.close();
        catalog = null;
        scanning = null;
        regular = fixture = null;
        first = 0;
        owner = server;
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        if (event.getServer() == owner) bind(null);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        bind(server);
        int tick = server.getTickCount();
        if (tick % 40 == 0)
            com.watermelon0117.aicraft.common.EngineeringTelemetry.broadcast(server);
        if (!server.isDedicatedServer() || sessions.isEmpty()) return;
        if (tick % 20 == 0) {
            sessions.entrySet().removeIf(pair -> {
                pair.getValue().messages = pair.getValue().receipts = 0;
                ServerPlayer p = server.getPlayerList().getPlayer(pair.getKey());
                return p == null || p.connection != pair.getValue().connection;
            });
            if (sessions.isEmpty()) { scanning = null; regular = fixture = null; return; }
        }
        if (catalog == null) catalog = new RemoteCatalog(DynamicModules.root(server));
        boolean bot = sessions.containsKey(FixtureServerDriver.BOT);
        if (scanning != null && scanning.isDone()) {
            try {
                List<Entry> checked = scanning.join();
                regular = View.choose(checked, false, regular);
                fixture = bot && scanningTests ? View.choose(checked, true, fixture) : null;
            } catch (Exception e) { System.err.println("AICRAFT_REMOTE_SYNC " + e); }
            scanning = null;
        }
        if (scanning == null && (tick % 20 == 0 || regular == null || (bot && fixture == null))) {
            scanningTests = bot;
            scanning = catalog.scan(bot);
        }

        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        Budget budget = new Budget();
        // Rotate by a full group, even when a group of new players joins at once.
        int start = first % players.size();
        for (int i = 0; i < players.size(); i++) {
            int pos = (start + i) % players.size();
            ServerPlayer player = players.get(pos);
            Session s = session(player);
            View view = FixtureServerDriver.BOT.equals(player.getUUID()) ? fixture : regular;
            if (s == null || view == null || !player.connection.isAcceptingMessages()) continue;
            if (s.transfer == null && s.sent == view) continue;
            var channel = player.connection.getConnection().channel();
            if (channel == null || !channel.isWritable()) continue;
            if (s.transfer == null) s.transfer = new Transfer(view, player, s);
            if (s.transfer.pump(player, s, view, budget)) {
                s.sent = s.transfer.view;
                s.transfer = null;
            }
            if (budget.chunks == 0 || budget.control == 0) {
                first = pos + 1;
                break;
            }
        }
    }
}
