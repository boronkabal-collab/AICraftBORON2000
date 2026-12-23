package com.watermelon0117.aicraft.dynamic;
import java.util.*;
import com.google.gson.JsonObject;
/** Singleplayer in-process transport; contains no client-side class references. */
public final class LocalModuleBridge {
 public record Message(UUID player,String target,String channel,JsonObject data) {}
 private static final ArrayDeque<Message> messages=new ArrayDeque<>();
 public static void validate(String channel,JsonObject data) {
  if(channel==null||channel.length()>64||data==null||data.toString().length()>16384)throw new IllegalArgumentException("Invalid module message");
 }
 public static synchronized void send(UUID player,String target,String channel,JsonObject data) {
  validate(channel,data);while(messages.size()>=256)messages.removeFirst();messages.addLast(new Message(player,target,channel,data.deepCopy()));
 }
 public static synchronized List<Message> drain(UUID player) {
  var result=new ArrayList<Message>();messages.removeIf(m->{if(m.player.equals(player)){result.add(m);return true;}return false;});return result;
 }
 public static synchronized void clear(){messages.clear();}
}
