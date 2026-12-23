package aicraft.dynamic;
import com.google.gson.*;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.TagParser;
import net.minecraft.core.BlockPos;
import java.util.*;
import java.nio.file.*;

/** Test infrastructure, not a mechanic template. World fixtures must use an isolated test area. */
public final class FixtureSupport {
 private FixtureSupport(){}
 private static void requireFixture(){if(!FixtureContext.active())throw new IllegalStateException("Test fixtures are disabled in production");}
 public static <T extends net.minecraft.world.entity.LivingEntity> LivingFixture<T> spawnLiving(
         ServerLevel level, T entity, net.minecraft.world.phys.Vec3 position) {
  requireFixture();
  entity.setPos(position.x, position.y, position.z);
  entity.setInvulnerable(false);
  entity.setHealth(entity.getMaxHealth());
  if(entity instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon)entity.setSilent(true);
  registerFixtureEntity(entity);
  if (!level.addFreshEntity(entity) || level.getEntity(entity.getUUID()) != entity) {
   entity.discard();
   throw new IllegalStateException("Test fixture could not register living target");
  }
  return new LivingFixture<>(entity);
 }
 public static <T extends net.minecraft.world.entity.Entity> T registerFixtureEntity(T entity){
  requireFixture();
  try{
   var plan=FixtureContext.currentPlan();
   entity.getPersistentData().putBoolean("aicraft_fixture_target",true);
   entity.getPersistentData().putString("aicraft_fixture_run",plan.get("run_id").getAsString());
   return entity;
  }catch(Exception e){throw new IllegalStateException("Cannot register controlled fixture actor",e);}
 }
 public record LivingFixture<T extends net.minecraft.world.entity.LivingEntity>(T entity)
         implements AutoCloseable {
  @Override public void close() { entity.discard(); }
 }
 public static net.minecraft.server.level.ServerPlayer liveActor(ModuleScope scope){
  requireFixture();
  var player=com.watermelon0117.aicraft.dynamic.VirtualTestPlayer.resolve(scope.server(),UUID.fromString(FixtureContext.actorUuid()));
  if(player==null||player.isRemoved()||player.connection.player!=player||player.serverLevel().getEntity(player.getUUID())!=player)
   throw new IllegalStateException("[fixture] Test actor is detached; resolve current bot by UUID, never test a cached removed player");
  return player;
 }
 public static net.minecraft.server.level.ServerPlayer teleportActor(ModuleScope scope,net.minecraft.world.phys.Vec3 position,float yaw,float pitch){
  var player=liveActor(scope);
  // The ServerPlayer path updates chunk/entity tracking as well as the network
  // position. Raw connection.teleport can leave a far-moved test actor detached.
  player.teleportTo(player.serverLevel(),position.x,position.y,position.z,yaw,pitch);
  player.fallDistance=0;
  return player;
 }
 /** Call after gameplay assertions/cleanup, before a long cooldown or upload wait. */
 public static net.minecraft.server.level.ServerPlayer waitSafely(ModuleScope scope){
  var player=liveActor(scope);
  try{
   var plan=FixtureContext.currentPlan();
   if(!plan.has("main_server")||!plan.get("main_server").getAsBoolean())throw new IllegalStateException("Main test arena required");
   int x=plan.get("spawn_x").getAsInt(),y=plan.get("spawn_y").getAsInt(),z=plan.get("spawn_z").getAsInt();
   player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
   var level=scope.server().overworld();
   for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++)
    level.setBlock(new BlockPos(x+dx,y-1,z+dz),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),2);
   player.teleportTo(level,x+.5,y,z+.5,0,0);player.fallDistance=0;
   player.getAbilities().flying=true;player.onUpdateAbilities();return player;
  }catch(RuntimeException e){throw new IllegalStateException("Cannot restore safe test platform",e);}
 }
 public static net.minecraft.server.level.ServerPlayer beginSurvivalPhase(ModuleScope scope){
  var player=liveActor(scope);player.getAbilities().flying=false;
  player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);player.fallDistance=0;return player;
 }
 public static ItemStack requestStack(ModuleScope scope,String requestId)throws Exception {
  requireFixture();
  if(!requestId.matches("[0-9a-f]{24}"))throw new IllegalArgumentException("Invalid request ID");
  Path file=scope.server().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("aicraft/engineering/requests/"+requestId+".json");
  var request=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
  ItemStack stack=ItemStack.parse(scope.server().registryAccess(),TagParser.parseTag(request.get("item_snbt").getAsString())).orElseThrow();
  if(!scope.owns(stack))throw new AssertionError("Exact request stack does not match active target: "+scope.targetKey());
  return stack.copyWithCount(1);
 }
 public static ItemStack equipFixture(Player fixture,ItemStack original){
  requireFixture();
  fixture.getInventory().selected=0;fixture.getInventory().setItem(0,original.copyWithCount(1));syncInventory(fixture);return fixture.getMainHandItem();
 }
 public static void syncInventory(Player fixture){
  requireFixture();fixture.getInventory().setChanged();
  if(fixture instanceof net.minecraft.server.level.ServerPlayer player){
   player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(player.getInventory().selected));
   player.containerMenu.broadcastChanges();
  }
 }
 public static final class FixturePlayer extends Player {
  public FixturePlayer(ServerLevel level){super(level,level.getSharedSpawnPos(),0,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"engineering-fixture"));}
  public boolean isCreative(){return false;}public boolean isSpectator(){return false;}
 }
 public static void check(boolean condition,String description,List<String> checks){if(!condition)throw new AssertionError(description);checks.add(description);}
 public static JsonObject beginReport(ModuleScope scope,String requestId,String version) {
  requireFixture();if(!FixtureContext.enabled(requestId,version))throw new IllegalStateException("Fixture report is not the active run");return ReportBuilder.server(requestId,scope.targetKey(),version);
 }
 public static void report(Path directory,JsonObject result,Throwable error)throws Exception {
  requireFixture();
  JsonObject finished=ReportBuilder.finish(result,error);
  String version=finished.get("version").getAsString();
  Files.createDirectories(directory);
  Files.writeString(directory.resolve("gameplay-"+version+".json"),boundedReport(finished));
 }
 /** Legacy API: nonempty untyped limitations remain fail-closed. Prefer beginReport/report. */
 public static void report(ModuleScope scope,Path directory,String requestId,String version,List<String> checks,Throwable error,String limitations)throws Exception {
  requireFixture();
  if(!version.matches("[A-Za-z0-9._-]{1,80}"))throw new IllegalArgumentException("Invalid report version");
  if(error==null&&checks.isEmpty())error=new AssertionError("No gameplay assertions executed");
  var result=new JsonObject();result.addProperty("request_id",requestId);result.addProperty("target_key",scope.targetKey());result.addProperty("version",version);
  result.addProperty("server_pid",ProcessHandle.current().pid());result.addProperty("status",error==null?"passed":"failed");
  if(error!=null)result.addProperty("error",error.toString());result.add("checks",new Gson().toJsonTree(checks));result.addProperty("limitations",limitations);
  Files.createDirectories(directory);Files.writeString(directory.resolve("gameplay-"+version+".json"),boundedReport(result));
 }
 public static String boundedReport(JsonObject report) {
  String text=new Gson().toJson(report);
  int bytes=text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
  if(bytes<=2000000)return text;
  var failed=new JsonObject();
  for(String key:java.util.List.of("request_id","target_key","version","server_pid","run_id"))
   if(report.has(key))failed.add(key,report.get(key));
  failed.addProperty("status","failed");failed.addProperty("error","Gameplay report exceeds reader limit: "+bytes+" UTF-8 bytes > 2000000. Reduce measurements; no evidence accepted.");
  failed.add("checks",new JsonArray());
  return new Gson().toJson(failed);
 }
}

