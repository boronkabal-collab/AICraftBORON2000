package com.watermelon0117.aicraft.common;

import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.network.CSyncSpecialItemsPacket;
import com.watermelon0117.aicraft.network.PacketHandler;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Side-agnostic read/write API.  Mod code should depend on this only.
 *
 * Use SpecialItemManager.get(level) to obtain the correct impl for the current side.
 */
public final class SpecialItemManager {
    /** Optional lookup without assuming that the world managers have already initialized. */
    public static ItemStack findCanonical(String id) {
        if(net.neoforged.fml.util.thread.EffectiveSide.get()==net.neoforged.fml.LogicalSide.SERVER) {
            return ServerSide.INSTANCE==null?null:ServerSide.data().data.get(id);
        }
        return ClientSide.CACHE.get(id);
    }
    private final boolean isServer;

    SpecialItemManager(boolean isServer) {
        this.isServer = isServer;
    }

    /* -----------------------------------------------------------
     *  1.  Public, side-agnostic API
     * ----------------------------------------------------------- */
    public static SpecialItemManager get(Level level) {
        if (level.isClientSide)
            return ClientSide.INSTANCE;          // client singleton
        return ServerSide.INSTANCE;              // server singleton (initialised in FMLServerStartingEvent)
    }

    public ItemStack getItem(String id) {
        ItemStack stack = backing().get(id);
        if (stack == null) throw new RuntimeException("SpecialItemManager: get non-exist item");
        return stack.copy();
    }

    public boolean hasItem(String id) {
        return backing().containsKey(id);
    }

    public List<ItemStack> list() {
        return backing().values().stream().map(ItemStack::copy).toList();
    }

    public void put(ItemStack stack) {
        checkServer();
        String id = MainItem.getID(stack);
        backing().put(id, stack.copy());
        dirtyAndSync();
    }

    public void remove(String id) {
        checkServer();
        if (!backing().containsKey(id)) throw new RuntimeException("SpecialItemManager: remove non-exist item");
        backing().remove(id);
        dirtyAndSync();
    }

    /* -----------------------------------------------------------
     *  2.  Internal helpers
     * ----------------------------------------------------------- */

    private Map<String, ItemStack> backing() {
        return !isServer
                ? ClientSide.CACHE
                : ServerSide.data().data;
    }

    private void dirtyAndSync() {
        if (isServer) {
            ServerSide.data().setDirty();
            ServerSide.syncCatalog();
            ServerSide.notifyMechanics();
        }
    }

    private void checkServer() {
        if (!isServer)
            throw new UnsupportedOperationException("Cannot mutate SpecialItemManager on the client");
    }

    public static final class ClientSide {
        private static final SpecialItemManager INSTANCE = new SpecialItemManager(false);
        private static final Map<String, ItemStack> CACHE = new ConcurrentHashMap<>();

        /* Packet handler fills the cache */
        public static void refill(Map<String, ItemStack> fresh) {
            CACHE.clear();
            fresh.forEach((id, stack) -> CACHE.put(id, stack.copy()));
        }

        public static List<ItemStack> list() {
            return CACHE.values().stream().map(ItemStack::copy).toList();
        }
    }

    public static final class ServerSide {
        private static SpecialItemManager INSTANCE;
        private static MinecraftServer SERVER;

        public static void init(MinecraftServer srv) {
            SERVER = srv;
            INSTANCE = new SpecialItemManager(true);
        }

        public static GlobalData data() {
            return GlobalData.get(SERVER);
        }

        public static void syncCatalog() {
            if (SERVER != null && !SERVER.getPlayerList().getPlayers().isEmpty())
                PacketHandler.sendToAllClients(CSyncSpecialItemsPacket.forCatalog(data().data));
        }

        public static void notifyMechanics() {
            if (SERVER != null) com.watermelon0117.aicraft.items.MechanicNotices.publish(SERVER, null);
        }
    }

    /* SavedData that lives in $WORLD/data/aicraft_special_items.dat */
    public static final class GlobalData extends SavedData {
        private static final String FILE_ID = "aicraft_special_items";
        private static final String TAG_KEY = "items";

        public final Map<String, ItemStack> data = new ConcurrentHashMap<>();

        static GlobalData get(MinecraftServer srv) {
            ServerLevel overworld = srv.overworld();
            return overworld.getDataStorage().computeIfAbsent(
                    new SavedData.Factory<>(GlobalData::new, GlobalData::load),
                    FILE_ID);
        }

        /* ----- SavedData (serialize) ----- */
        @Override
        public CompoundTag save(CompoundTag nbt, HolderLookup.Provider registries) {
            CompoundTag all = new CompoundTag();
            data.forEach((id, stack) -> all.put(id, stack.saveOptional(registries)));
            nbt.put(TAG_KEY, all);
            return nbt;
        }

        static GlobalData load(CompoundTag nbt, HolderLookup.Provider registries) {
            GlobalData d = new GlobalData();
            CompoundTag all = nbt.getCompound(TAG_KEY);
            all.getAllKeys().forEach(id -> {
                ItemStack stack = ItemStack.parseOptional(registries, all.getCompound(id));
                if (!stack.isEmpty()) {
                    d.data.put(id, stack);
                }
            });
            return d;
        }
    }
}
