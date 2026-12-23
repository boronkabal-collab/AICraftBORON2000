package com.watermelon0117.aicraft.common;
import com.google.gson.*;
import java.nio.file.*;
import java.time.*;
public final class EngineeringQueue {
 public record Status(int queued,int running,int awaiting,int agent,int awaitingAnswer) {
  public int active(){return queued+running+awaiting+awaitingAnswer;}
  public String summary(){return " В очереди: "+queued+". В работе: "+running+". Ожидают игру: "+awaiting+". Ожидают ответа: "+awaitingAnswer+".";}
 }
 public static Status read(Path root) {return read(root,null);}
 public static Status read(Path root,java.util.UUID player) {
  boolean online=false;JsonObject phases=new JsonObject();
  try {
   var status=JsonParser.parseString(Files.readString(root.resolve("agent-status.json"))).getAsJsonObject();
   long age=Duration.between(Instant.parse(status.get("heartbeat_at").getAsString()),Instant.now()).getSeconds();
   online=age>=-5&&age<15&&status.get("worker_status").getAsString().equals("watching")
     &&ProcessHandle.of(status.get("pid").getAsLong()).map(ProcessHandle::isAlive).orElse(false);
   if(online)phases=status.getAsJsonObject("phases");
  }catch(Exception ignored){}
  int queued=0,running=0,awaiting=0,awaitingAnswer=0;
  Path folder=root.resolve("requests");
  if(Files.isDirectory(folder))try(var files=Files.list(folder)) {
   for(var path:files.filter(p->p.getFileName().toString().matches("[0-9a-f]{24}[.]json")).toList())try {
    if(Files.size(path)>262144)continue;
    var request=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    if(player!=null&&(!request.has("requester_uuid")||!player.toString().equals(request.get("requester_uuid").getAsString())))continue;
    String id=path.getFileName().toString().replace(".json","");
    String state=request.has("status")?request.get("status").getAsString():"";
    String phase=phases!=null&&phases.has(id)?phases.get(id).getAsString():"";
    if(phase.equals("rejected")||phase.equals("verified")||phase.equals("needs_attention")||java.util.Set.of("rejected","verified","needs_attention","cancelled").contains(state)||(request.has("operator_cancelled")&&request.get("operator_cancelled").getAsBoolean()))continue;
    if(java.util.Set.of("completed","completed_partial","cancelled","rejected","verified","needs_attention").contains(state))continue;
    if(state.equals("stopping")||phase.equals("stopping")){running++;continue;}
    if(state.equals("awaiting_user")){awaiting++;continue;}
    if(online&&(phase.equals("running")||phase.equals("claimed"))){running++;continue;}
    if(online&&phase.equals("awaiting_game")){awaiting++;continue;}
    if(state.equals("processing")){running++;continue;}
    if(state.equals("pending")||phase.equals("retry_pending"))queued++;
   }catch(Exception ignored){}
  }catch(Exception ignored){}
  return new Status(queued,running,awaiting,!online?0:running>0?2:awaiting>0?3:1,awaitingAnswer);
 }
}
