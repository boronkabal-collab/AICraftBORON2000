package com.watermelon0117.aicraft.common;
import com.google.gson.*;
import java.nio.file.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.TagParser;
import net.minecraft.core.component.DataComponents;
import com.watermelon0117.aicraft.network.*;
import com.watermelon0117.aicraft.dynamic.RemoteModules;

/** Public Tab entries and a separate, owner-only page when the engineering table is open. */
public final class EngineeringTelemetry {
 private static final java.util.Map<java.util.UUID,Integer> pages=new java.util.HashMap<>();
 public static void page(java.util.UUID owner,int page){pages.put(owner,Math.max(0,Math.min(10000,page)));}
 public static void broadcast(MinecraftServer server) {
  try {
   if(server.getPlayerList().getPlayers().isEmpty()){pages.clear();return;}
   var journals=new java.util.HashMap<String,EngineeringHistory>();
   for(var player:server.getPlayerList().getPlayers()){
    if(RemoteModules.ready(player)&&player.containerMenu instanceof com.watermelon0117.aicraft.menu.AICraftingTableMenu menu
       &&"engineering".equals(menu.blockEntity.mode())&&menu.stillValid(player)){
     journals.put(player.getUUID().toString(),new EngineeringHistory(player.getUUID()));
    }else pages.remove(player.getUUID());
   }
   Path root=server.getWorldPath(LevelResource.ROOT).resolve("aicraft/engineering");
   JsonObject phases=new JsonObject(),details=new JsonObject();
   Path status=root.resolve("agent-status.json");
   if(Files.isRegularFile(status))try{
    var state=JsonParser.parseString(Files.readString(status)).getAsJsonObject();
    if(state.has("phases")&&state.get("phases").isJsonObject())phases=state.getAsJsonObject("phases");
    if(state.has("details")&&state.get("details").isJsonObject())details=state.getAsJsonObject("details");
   }catch(Exception ignored){}
   var own=new java.util.HashMap<String,java.util.List<JsonObject>>();
   JsonArray entries=new JsonArray();var counts=new java.util.HashMap<String,Integer>();
   try(var files=Files.list(root.resolve("requests"))) {
    for(Path file:files.sorted(java.util.Comparator.comparingLong((Path p)->p.toFile().lastModified()).reversed()).toList()) {
     try {
     if(!file.getFileName().toString().matches("[0-9a-f]{24}[.]json")||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>262144)continue;
     var req=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
     String id=req.get("request_id").getAsString(),owner=req.get("requester_uuid").getAsString();
     if(!file.getFileName().toString().equals(id+".json"))continue;
     String phase=EngineeringHistory.phase(req,phases);
     int progress=switch(phase){case "pending","retry_pending"->0;case "claimed"->5;case "running","processing","awaiting_game","awaiting_user","stopping"->10;default->-1;};
     if(progress>=0&&Files.isRegularFile(root.resolve("stop-requests").resolve(id+".json")))phase="stopping";
     if(progress>=0&&details.has(id)&&details.get(id).isJsonObject()){
      var detail=details.getAsJsonObject(id);
      if(detail.has("progress")&&detail.get("progress").isJsonPrimitive())progress=Math.clamp(detail.get("progress").getAsInt(),0,99);
     }
     var journal=journals.get(owner);
     if(journal!=null)journal.add(req,phase,progress,file.toFile().lastModified()/1000);
     if(progress<0)continue;
     var item=new JsonObject();item.addProperty("request_id",id);String name=req.get("item_name").getAsString();
     item.addProperty("name",name.substring(0,Math.min(100,name.length())));item.addProperty("phase",phase);item.addProperty("progress",progress);
     own.computeIfAbsent(owner,k->new java.util.ArrayList<>()).add(item);
     if(counts.getOrDefault(owner,0)>=2)continue;
     var entry=new JsonObject();entry.addProperty("request_id",id);entry.addProperty("owner",owner);entry.addProperty("name",req.get("item_name").getAsString()+(phase.equals("awaiting_user")?" (ждёт ответа)":""));entry.addProperty("progress",progress);entry.addProperty("phase",phase);
     ItemStack stack=ItemStack.parse(server.registryAccess(),TagParser.parseTag(req.get("item_snbt").getAsString())).orElse(ItemStack.EMPTY);
     stack.remove(DataComponents.CUSTOM_NAME);stack.remove(DataComponents.LORE);
     if(com.watermelon0117.aicraft.items.MainItem.isMainItem(stack)){
      var src=com.watermelon0117.aicraft.items.MainItem.getAICraftData(stack);var small=new net.minecraft.nbt.CompoundTag();
      small.putString("id",src.getString("id"));small.putString("name",src.getString("name"));var tag=new net.minecraft.nbt.CompoundTag();tag.put("aicraft",small);
      stack.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(tag));
     }
     entry.addProperty("stack",stack.copyWithCount(1).saveOptional(server.registryAccess()).toString());
     entries.add(entry);counts.merge(owner,1,Integer::sum);
     if(entries.toString().length()>7000||EngineeringHistory.bytes(entries)>10000)entries.remove(entries.size()-1);
     }catch(Exception invalidEntry){/* A malformed request must not freeze every player's Tab. */}
    }
   }
   var data=new JsonObject();data.add("entries",entries);
   var online=new java.util.HashSet<java.util.UUID>();
   for(var player:server.getPlayerList().getPlayers()){
    online.add(player.getUUID());if(!RemoteModules.ready(player))continue;
    var list=own.getOrDefault(player.getUUID().toString(),java.util.List.of());
    int requested=pages.getOrDefault(player.getUUID(),0);
    int page=Math.min(requested,Math.max(0,(list.size()-1)/3));
    var privateData=data.deepCopy();var jobs=new JsonArray();
    for(int i=page*3;i<Math.min(list.size(),page*3+3);i++)jobs.add(list.get(i));
    privateData.add("own_jobs",jobs);privateData.addProperty("job_page",page);privateData.addProperty("job_total",list.size());
    var journal=journals.get(player.getUUID().toString());
    if(journal!=null)pages.put(player.getUUID(),journal.attach(root,requested,privateData));
    privateData.addProperty("can_inspect",EngineeringRequestInspection.authorized(player.getUUID()));
    RemoteModules.send(player,"engineering_status",privateData);
   }
   pages.keySet().retainAll(online);
  }catch(Exception e){System.err.println("AICRAFT_QUEUE_TELEMETRY "+e.getClass().getSimpleName());}
 }
}
