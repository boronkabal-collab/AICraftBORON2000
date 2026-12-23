package com.watermelon0117.aicraft.dynamic;
import com.google.gson.*;import net.minecraft.server.level.ServerPlayer;import java.nio.file.*;import java.util.*;import java.security.MessageDigest;
/** Authenticated, bounded uploads bound to the current production artifact. */
public final class OwnerVisualFrames {
 private record Upload(long at,String[] parts){}
 private static final Map<UUID,long[]> rates=new HashMap<>();
 private static final Map<String,Upload> uploads=new HashMap<>();
 public static void receive(ServerPlayer player,JsonObject packet)throws Exception{
  long second=System.currentTimeMillis()/1000;var rate=rates.computeIfAbsent(player.getUUID(),k->new long[]{second,0});if(rate[0]!=second){rate[0]=second;rate[1]=0;}if(++rate[1]>40)return;if(rates.size()>256)rates.entrySet().removeIf(e->e.getValue()[0]<second-120);
  if(!packet.has("capture_mode")||!packet.get("capture_mode").getAsString().equals("offscreen_box"))return;
  Path root=DynamicModules.root(player.getServer());String request=packet.get("request_id").getAsString(),sha=packet.get("sha256").getAsString(),batch=packet.get("batch").getAsString();
  if(!request.matches("[0-9a-f]{24}")||!sha.matches("[0-9a-f]{64}")||!batch.matches("[0-9a-f-]{36}"))return;
  var req=JsonParser.parseString(Files.readString(root.resolve("requests").resolve(request+".json"))).getAsJsonObject();
  if(!player.getStringUUID().equals(req.get("requester_uuid").getAsString()))return;
  String target=packet.get("target_key").getAsString(),key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(target.getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0,32);
  var active=JsonParser.parseString(Files.readString(root.resolve("active").resolve(key+".json"))).getAsJsonObject();
  for(String f:new String[]{"request_id","target_key","version","sha256"})if(!active.get(f).equals(packet.get(f)))return;
  int frame=packet.get("frame").getAsInt(),part=packet.get("part").getAsInt(),total=packet.get("total").getAsInt();String data=packet.get("png").getAsString();
  if(frame<0||frame>2||total<1||total>67||part<0||part>=total||data.length()>8000)return;
  long now=System.currentTimeMillis();uploads.entrySet().removeIf(e->now-e.getValue().at()>120000);
  String id=player.getStringUUID()+"/"+request+"/"+batch+"/"+frame;
  if(!uploads.containsKey(id)&&uploads.size()>=24)return;
  var upload=uploads.computeIfAbsent(id,k->new Upload(now,new String[total]));if(upload.parts().length!=total)return;upload.parts()[part]=data;
  if(Arrays.stream(upload.parts()).anyMatch(Objects::isNull))return;uploads.remove(id);
  byte[] png=Base64.getDecoder().decode(String.join("",upload.parts()));if(png.length<33||png.length>400000||png[0]!=(byte)137||png[1]!=80||png[2]!=78||png[3]!=71)return;
  Path folder=root.resolve("owner-frames").resolve(request).resolve(sha).resolve(batch);Files.createDirectories(folder);String name="owner-frame-"+frame+".png";Files.write(folder.resolve(name),png);
  var meta=new JsonObject();for(String f:new String[]{"request_id","target_key","version","sha256","client_pid"})meta.add(f,packet.get(f));meta.addProperty("player_uuid",player.getStringUUID());meta.addProperty("screenshot",name);meta.addProperty("screenshot_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));meta.addProperty("capture_mode","offscreen_box");meta.addProperty("phase","box_view_"+frame);meta.addProperty("received_at",java.time.Instant.now().toString());Files.writeString(folder.resolve("frame-"+frame+".json"),meta.toString());
 }
}
