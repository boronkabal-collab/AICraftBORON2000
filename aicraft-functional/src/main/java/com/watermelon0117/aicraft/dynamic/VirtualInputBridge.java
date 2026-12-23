package com.watermelon0117.aicraft.dynamic;
import com.google.gson.*;
import net.minecraft.server.level.ServerPlayer;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
/** Internal virtual-driver dispatch. Does not attest physical keyboard or network input. */
public final class VirtualInputBridge {
 private VirtualInputBridge(){}
 private static DynamicMechanic candidate(ServerPlayer p) {
  if(!(p instanceof VirtualTestPlayer)||p.isRemoved()||p.isSpectator()||p.getServer()==null||!p.getServer().isSameThread())return null;
  if(VirtualTestPlayer.resolve(p.getServer(),p.getUUID())!=p)return null;
  String target=DynamicModules.targetKey(p.getMainHandItem());
  if(target.isEmpty()||!DynamicModules.hasTestTarget(target))return null;
  try {
   String name=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(target.getBytes(StandardCharsets.UTF_8))).substring(0,32)+".json";
   Path path=DynamicModules.root(p.getServer()).resolve("test-active").resolve(name);
   var m=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
   if(!target.equals(m.get("target_key").getAsString())||!p.getStringUUID().equals(m.get("test_player_uuid").getAsString())||!FixtureServerDriver.matchesTest(m))return null;
   return DynamicModules.find(p.getMainHandItem(),p);
  }catch(Exception e){return null;}
 }
 public static boolean attackAir(ServerPlayer p) {
  var m=candidate(p);if(m==null)return false;
  com.watermelon0117.aicraft.nativecode.NativeRuntime.run("attack",p.getMainHandItem(),p.serverLevel(),p,null,p.position());
  p.resetAttackStrengthTicker();return true;
 }
 public static boolean clientMessage(ServerPlayer p,String channel,JsonObject data) throws Exception {
  var m=candidate(p);if(m==null)return false;
  LocalModuleBridge.validate(channel,data);m.onClientMessage(p,channel,data.deepCopy());return true;
 }
}
