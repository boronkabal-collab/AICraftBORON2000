package com.watermelon0117.aicraft.dynamic;
import com.watermelon0117.aicraft.nativecode.NativeMechanic;
/** Server-side plugin contract, API version 1. All lifecycle callbacks run on the server thread. */
public interface DynamicMechanic extends NativeMechanic {
    default void onLoad(ModuleScope scope) throws Exception {}
    default void onClientMessage(net.minecraft.server.level.ServerPlayer player,String channel,com.google.gson.JsonObject data) throws Exception {}
    default void onUnload() throws Exception {}
}
