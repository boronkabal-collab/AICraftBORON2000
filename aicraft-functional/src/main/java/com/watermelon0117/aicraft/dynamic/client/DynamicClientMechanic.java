package com.watermelon0117.aicraft.dynamic.client;
import com.google.gson.JsonObject;
/** Optional arbitrary client plugin. No client classes may be referenced by the server entry class. */
public interface DynamicClientMechanic {
 void onLoad(ClientModuleScope scope) throws Exception;
 default void onUnload() throws Exception {}
 default void onServerMessage(String channel,JsonObject data) throws Exception {}
}
