package com.watermelon0117.aicraft.abilities;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import com.watermelon0117.aicraft.gpt.GenerationContext;
import com.watermelon0117.aicraft.gpt.opanai.OpenAIResponsesClient;

public final class CraftResearch {
    private static final Map<String,CompletableFuture<String>> cache=new LinkedHashMap<>();
    private static net.minecraft.server.MinecraftServer owner;
    private static CraftResearchStore state;
    private static void initialize() {
        var server=net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if(server==null)throw new IllegalStateException("Research requires an active server");
        if(server!=owner) {
            owner=server;cache.clear();
            state=server.overworld().getDataStorage().computeIfAbsent(
                new net.minecraft.world.level.saveddata.SavedData.Factory<>(CraftResearchStore::new,CraftResearchStore::load),"aicraft_craft_research");
        }
    }
    private static void dirty() {var data=state;owner.execute(data::setDirty);}
    public static CompletableFuture<String> get(String recipeKey,String ingredients) {
        return get(recipeKey, ingredients, null);
    }
    public static synchronized CompletableFuture<String> get(String recipeKey, String ingredients, GenerationContext context) {
        String key=CraftingLogic.researchKey(recipeKey);
        initialize();
        synchronized(state) {if(state.reports.containsKey(key))return CompletableFuture.completedFuture(state.reports.get(key));}
        var existing=cache.get(key);if(existing!=null)return existing;
        var future=OpenAIResponsesClient.research(ingredients,context);cache.put(key,future);
        while(cache.size()>64) cache.remove(cache.keySet().iterator().next());
        var data=state;var server=owner;
        future.whenComplete((value,error)->{
            synchronized(CraftResearch.class) {cache.remove(key,future);}
            if(error==null) {
                synchronized(data) {data.reports.put(key,value);while(data.reports.size()>64)data.reports.remove(data.reports.keySet().iterator().next());}
                server.execute(data::setDirty);
            }
        });
        return future;
    }
    public static String normalize(String name) {return name.toLowerCase(Locale.ROOT).replace('ё','е').replaceAll("[^\\p{L}\\p{N}]+"," ").strip();}
    public static synchronized Set<String> previous(String key) {
        initialize();synchronized(state) {return new LinkedHashSet<>(state.names.getOrDefault(key,new LinkedHashSet<>()));}
    }
    public static synchronized void remember(String key,String[] names,String[] ids) {
        initialize();synchronized(state) {
        var set=state.names.computeIfAbsent(key,k->new LinkedHashSet<>());
        for(String name:names) {String normalized=normalize(name);set.remove(normalized);set.add(normalized);}
        while(set.size()>120)set.remove(set.iterator().next());
        while(state.names.size()>512)state.names.remove(state.names.keySet().iterator().next());
        }dirty();
    }
}
