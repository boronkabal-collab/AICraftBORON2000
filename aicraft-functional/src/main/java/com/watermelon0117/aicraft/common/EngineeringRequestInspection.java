package com.watermelon0117.aicraft.common;
import com.google.gson.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import com.watermelon0117.aicraft.dynamic.RemoteModules;
/** Request text is disclosed on demand only to the explicitly designated moderator. */
public final class EngineeringRequestInspection {
 private static final Set<String> INSPECTORS=Arrays.stream(System.getProperty("aicraft.requestInspectors","").split(","))
     .map(String::strip).filter(s->!s.isEmpty()).map(s->s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
 public static boolean authorized(UUID player){return player!=null&&INSPECTORS.contains(player.toString());}
 public static boolean validId(String id){return id!=null&&id.matches("[0-9a-f]{24}");}
 public static void receive(ServerPlayer player,String payload){
  if(!authorized(player.getUUID())||payload.length()>128)return;
  try{
   var query=JsonParser.parseString(payload).getAsJsonObject();String id=query.get("request_id").getAsString();if(!validId(id))return;
   Path p=player.getServer().getWorldPath(LevelResource.ROOT).resolve("aicraft/engineering/requests").resolve(id+".json");
   if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.size(p)>262144)return;
   var q=JsonParser.parseString(Files.readString(p)).getAsJsonObject();if(!id.equals(q.get("request_id").getAsString()))return;
   var out=new JsonObject();out.addProperty("request_id",id);out.addProperty("name",q.get("item_name").getAsString());
   out.addProperty("owner",q.get("requester_uuid").getAsString());out.addProperty("text",q.has("user_mechanic_description")?q.get("user_mechanic_description").getAsString():"");
   if(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>27000){out.addProperty("text","Текст слишком велик для просмотра.");}
   RemoteModules.send(player,"request_text",out);
  }catch(Exception ignored){}
 }
}
