package com.watermelon0117.aicraft.dynamic;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Request-scoped internal actors, enabled explicitly by the server test flag. */
@EventBusSubscriber(modid="aicraft")
public final class FixtureServerDriver {
    private static final boolean ENABLED=Boolean.getBoolean("aicraft.test.fixture")||Boolean.getBoolean("aicraft.test.main_server");
    private JsonObject plan;
    private String failedRun;
    private final Set<UUID> equipped=new HashSet<>();
    private static int ticks;
    public static final UUID BOT=UUID.nameUUIDFromBytes("OfflinePlayer:AICraftTestBot".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    private static final boolean MAIN=Boolean.getBoolean("aicraft.test.main_server");
    private static final Map<Path,FixtureServerDriver> sessions=new HashMap<>();
    private final Path file;
    private FixtureServerDriver(Path file){this.file=file;}
    private void close(){
        if(plan!=null&&plan.has("player_uuid")){
            var id=UUID.fromString(plan.get("player_uuid").getAsString());
            var actor=VirtualTestPlayer.get(id);
            if(actor!=null){
                String run=plan.get("run_id").getAsString();
                for(var entity:actor.serverLevel().getAllEntities())if(run.equals(entity.getPersistentData().getString("aicraft_fixture_run")))entity.discard();
            }
            VirtualTestPlayer.close(id);
            try{record("closed",-1);}catch(Exception ignored){}
        }
        plan=null;equipped.clear();
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if(!ENABLED)return;
        VirtualTestPlayer.advance();
        ticks++; // Input edges and one-tick combinations must not skip odd ticks.
        var paths=new HashSet<Path>();paths.add(Path.of("fixture-plan.json"));
        try{var directory=Path.of("fixture-plans");if(Files.isDirectory(directory))try(var files=Files.list(directory)){
            files.filter(p->p.getFileName().toString().matches("[0-9a-f-]{36}\\.json")).forEach(paths::add);
        }}catch(Exception e){System.err.println("FIXTURE_SCAN_FAILED "+e);}
        for(var path:List.copyOf(sessions.keySet()))if(!paths.contains(path)){sessions.remove(path).close();}
        for(var path:paths)sessions.computeIfAbsent(path,FixtureServerDriver::new).process(event);
    }
    @SubscribeEvent public static void stopping(net.neoforged.neoforge.event.server.ServerStoppingEvent event){
        for(var session:sessions.values())session.close();sessions.clear();VirtualTestPlayer.close();
    }
    private void process(ServerTickEvent.Post event){
        try {
            Files.writeString(Path.of("fixture-server-ready.json"),"{\"server_pid\":"+ProcessHandle.current().pid()+",\"virtual_players\":"+VirtualTestPlayer.count()+",\"heap_used\":"+(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())+",\"tick\":"+event.getServer().getTickCount()+"}");
            if(!Files.exists(file)){close();return;}
            if(System.currentTimeMillis()-Files.getLastModifiedTime(file).toMillis()>120000){close();return;}
            var next=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if(next.has("idle")&&next.get("idle").getAsBoolean()){close();return;}
            if(next.get("run_id").getAsString().equals(failedRun))return;
            if(plan==null||!plan.get("run_id").equals(next.get("run_id"))) {
                close();plan=next;actionStart=-1;miningUntil=-1;executed.clear();
                if(MAIN&&(!plan.has("main_server")||!plan.get("main_server").getAsBoolean()||!validIdentity(plan,file)))
                    throw new IllegalArgumentException("Main-server fixture must use the dedicated bot");
                var level=event.getServer().overworld();
                if(!MAIN){
                    for(var entity:level.getAllEntities())if(!(entity instanceof net.minecraft.world.entity.player.Player))entity.discard();
                    if(plan.has("spawn_x"))level.setDefaultSpawnPos(new net.minecraft.core.BlockPos(plan.get("spawn_x").getAsInt(),-60,plan.get("spawn_z").getAsInt()),0);
                } else {
                    // Assigned remote platform; never change spawn or sweep unrelated world entities.
                    int x=plan.get("spawn_x").getAsInt(),z=plan.get("spawn_z").getAsInt(),y=plan.get("spawn_y").getAsInt()-1;
                    for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++)
                        level.setBlock(new net.minecraft.core.BlockPos(x+dx,y,z+dz),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),2);
                }
                record("arena_ready",event.getServer().getTickCount());
            }
            plan=next;
            boolean virtual=plan.has("virtual_player")&&plan.get("virtual_player").getAsBoolean();
            var player=VirtualTestPlayer.resolve(event.getServer(),UUID.fromString(plan.get("player_uuid").getAsString()));
            if(virtual && player==null)player=VirtualTestPlayer.create(event.getServer().overworld(),UUID.fromString(plan.get("player_uuid").getAsString()),plan.get("spawn_x").getAsDouble()+.5,plan.get("spawn_y").getAsDouble(),plan.get("spawn_z").getAsDouble()+.5);
            if(virtual && player instanceof VirtualTestPlayer vp && equipped.contains(player.getUUID())){
                if(plan.has("allow_action")&&plan.get("allow_action").getAsBoolean())virtualInputs(vp,event.getServer().getTickCount());
                else vp.cancelMining();
                return;
            }
            if(player instanceof VirtualTestPlayer vp && vp.age<65)return;
            if(player==null||!equipped.add(player.getUUID()))return;
            var stack=ItemStack.parse(event.getServer().registryAccess(),TagParser.parseTag(plan.get("item_snbt").getAsString())).orElseThrow();
            if(com.watermelon0117.aicraft.items.MainItem.isMainItem(stack))
                com.watermelon0117.aicraft.common.SpecialItemManager.get(player.level()).put(stack);
            if(plan.has("spawn_x"))player.teleportTo(event.getServer().overworld(),plan.get("spawn_x").getAsDouble()+0.5,plan.has("spawn_y")?plan.get("spawn_y").getAsDouble():-60,plan.get("spawn_z").getAsDouble()+0.5,0,0);
            if(MAIN){player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);player.getPersistentData().remove(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG);}
            player.getInventory().clearContent();player.removeAllEffects();player.setHealth(player.getMaxHealth());player.clearFire();
            player.getInventory().selected=0;player.getInventory().setItem(0,stack.copy());
            if(plan.has("equip_head")&&plan.get("equip_head").getAsBoolean())player.setItemSlot(EquipmentSlot.HEAD,stack.copy());
            player.getInventory().setChanged();player.containerMenu.broadcastChanges();
            record("equipped",event.getServer().getTickCount());
        }catch(Exception error){
            // Do not repeatedly recreate an actor and replay a failed mining recipe.
            if(miningUntil>=0 && plan!=null && plan.has("run_id"))failedRun=plan.get("run_id").getAsString();
            close();System.err.println("FIXTURE_DRIVER_ERROR "+error);error.printStackTrace();
        }
    }
    private int actionStart=-1;
    private int miningUntil=-1;
    private final Set<Integer> executed=new HashSet<>();
    private void virtualInputs(VirtualTestPlayer player,int now)throws Exception {
        if(actionStart<0)actionStart=now;
        if(!plan.has("quick_inputs"))throw new IllegalArgumentException("Explicit virtual input recipe required");
        var steps=plan.getAsJsonArray("quick_inputs");
        boolean sneak=false;
        for(var element:steps){
            var step=element.getAsJsonObject();int start=step.get("tick").getAsInt();
            if(now-actionStart>=start&&now-actionStart<start+step.get("hold_ticks").getAsInt())
                for(var key:step.getAsJsonArray("keys"))if(key.getAsString().equals("sneak"))sneak=true;
        }
        if(player.isShiftKeyDown()!=sneak){player.inputSneak(sneak);record(sneak?"virtual_sneak_pressed":"virtual_sneak_released",now);}
        if(player.continueMining(now))record("virtual_mine_completed",now);
        for(int i=0;i<steps.size();i++){
            var step=steps.get(i).getAsJsonObject();int tick=step.get("tick").getAsInt();
            if(now-actionStart<tick||!executed.add(i))continue;
            for(var key:step.getAsJsonArray("keys"))switch(key.getAsString()){
                case "sneak" -> {} // All modifier edges are applied before action edges.
                case "use" -> player.useHeldItem();
                case "mine" -> {
                    var hold=step.get("hold_ticks");
                    if(!hold.isJsonPrimitive() || !hold.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("Expected numeric mining hold");
                    int duration=hold.getAsBigDecimal().intValueExact();
                    if(now<miningUntil || duration<1 || duration>100)throw new IllegalArgumentException("Invalid or overlapping mining hold");
                    miningUntil=now+duration;
                    if(player.startMining(now,duration))record("virtual_mine_completed",now);
                }
                case "attack" -> {
                    var targets=player.serverLevel().getEntities(player,player.getBoundingBox().inflate(6),e->e.getPersistentData().getBoolean("aicraft_fixture_target") && plan.get("run_id").getAsString().equals(e.getPersistentData().getString("aicraft_fixture_run")) && e.isAlive());
                    targets.sort(java.util.Comparator.comparingDouble(player::distanceToSqr));
                    player.attackTarget(targets.isEmpty()?null:targets.get(0));
                }
                default -> throw new IllegalArgumentException("Unsupported virtual action: "+key.getAsString());
            }
            record("virtual_action_executed",now);
        }
    }
    public static boolean matchesTest(JsonObject manifest){
        return sessions.values().stream().anyMatch(s->s.plan!=null&&s.plan.get("player_uuid").equals(manifest.get("test_player_uuid"))&&s.plan.get("run_id").equals(manifest.get("test_run_id"))&&s.plan.get("request_id").equals(manifest.get("request_id"))&&s.plan.get("version").equals(manifest.get("version")));
    }
    private static boolean validIdentity(JsonObject p,Path file){
        String id=p.get("player_uuid").getAsString();
        if(file.equals(Path.of("fixture-plan.json")))return BOT.toString().equals(id);
        String expected=UUID.nameUUIDFromBytes(("AICraftVirtual:"+p.get("request_id").getAsString()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return expected.equals(id)&&file.getFileName().toString().equals(id+".json");
    }
    @SubscribeEvent public static void use(PlayerInteractEvent.RightClickItem event) {
        if(!ENABLED||event.getLevel().isClientSide)return;
        for(var session:sessions.values())if(session.plan!=null&&event.getEntity().getStringUUID().equals(session.plan.get("player_uuid").getAsString()))
            try{session.record("server_use_received",event.getLevel().getServer().getTickCount());}catch(Exception error){System.err.println("FIXTURE_RECORD_FAILED "+error);}
    }
    @SubscribeEvent(receiveCanceled=true)
    public static void miningClick(PlayerInteractEvent.LeftClickBlock event) {
        if(ENABLED && event.getEntity() instanceof VirtualTestPlayer player)player.observeMiningClick(event);
    }
    @SubscribeEvent(receiveCanceled=true)
    public static void miningBreak(BlockEvent.BreakEvent event) {
        if(ENABLED && event.getPlayer() instanceof VirtualTestPlayer player)player.observeMiningBreak(event);
    }
    private void record(String stage,long tick)throws Exception {
        var row=new JsonObject();row.addProperty("stage",stage);row.addProperty("tick",tick);row.add("run_id",plan.get("run_id"));
        Files.writeString(Path.of("fixture-server-events.jsonl"),row+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
}
