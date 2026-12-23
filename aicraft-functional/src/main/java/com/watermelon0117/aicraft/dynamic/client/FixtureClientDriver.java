package com.watermelon0117.aicraft.dynamic.client;

import com.google.gson.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** Actual client action and framebuffer capture; never enabled on player clients. */
@EventBusSubscriber(modid="aicraft",value=Dist.CLIENT)
public final class FixtureClientDriver {
    private static final boolean ENABLED=Boolean.getBoolean("aicraft.test.fixture")||Boolean.getBoolean("aicraft.test.client");
    private static JsonObject plan;private static int ticks,shots;private static boolean acted,capture;private static long lastConnect,lastPoll;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if(!ENABLED)return;var mc=Minecraft.getInstance();
        try {
            long now=System.currentTimeMillis();
            if(now-lastPoll>=500){
                lastPoll=now;
                var next=JsonParser.parseString(Files.readString(Path.of("fixture-plan.json"))).getAsJsonObject();
                if(plan==null||!java.util.Objects.equals(plan.get("run_id"),next.get("run_id"))||!java.util.Objects.equals(plan.get("idle"),next.get("idle"))){
                    plan=next;ticks=0;shots=0;acted=false;capture=false;
                    mc.options.keyUse.setDown(false);mc.options.keyAttack.setDown(false);
                }
                plan=next;
                var ready=new JsonObject();ready.addProperty("client_pid",ProcessHandle.current().pid());ready.addProperty("at_ms",now);
                ready.addProperty("connected",mc.player!=null&&mc.level!=null);
                if(mc.player!=null)ready.addProperty("player_uuid",mc.player.getStringUUID());
                Files.writeString(Path.of("fixture-client-ready.json"),ready.toString());
            }
            if(plan==null||!plan.has("player_uuid"))return;
            mc.getWindow().setFramerateLimit(plan.has("idle")&&plan.get("idle").getAsBoolean()?2:10);
            String desired=plan.get("player_uuid").getAsString();
            if(mc.player!=null&&!mc.player.getStringUUID().equals(desired)){if(mc.getConnection()!=null)mc.getConnection().getConnection().disconnect(net.minecraft.network.chat.Component.literal("Fixture identity switch"));mc.disconnect();lastConnect=0;return;}
            if(mc.player==null||mc.level==null||mc.gameMode==null){
                if(now-lastConnect>=15000&&!(mc.screen instanceof net.minecraft.client.gui.screens.ConnectScreen)){
                    lastConnect=now;
                    if(!mc.getUser().getProfileId().toString().equals(desired)){
                        // Only this offline fixture JVM can switch identity; no credentials are used.
                        var user=new net.minecraft.client.User(plan.get("username").getAsString(),java.util.UUID.fromString(desired),"0",java.util.Optional.empty(),java.util.Optional.empty(),mc.getUser().getType());
                        var field=java.util.Arrays.stream(Minecraft.class.getDeclaredFields()).filter(f->f.getType()==net.minecraft.client.User.class).findFirst().orElseThrow();
                        field.setAccessible(true);field.set(mc,user);
                    }
                    net.minecraft.client.gui.screens.ConnectScreen.startConnecting(new net.minecraft.client.gui.screens.TitleScreen(),mc,
                        new net.minecraft.client.multiplayer.resolver.ServerAddress("127.0.0.1",Integer.getInteger("aicraft.test.port",25575)),
                        new net.minecraft.client.multiplayer.ServerData("Fixture","127.0.0.1:"+Integer.getInteger("aicraft.test.port",25575),net.minecraft.client.multiplayer.ServerData.Type.OTHER),false,null);
                }
                return;
            }
            if(plan.has("idle")&&plan.get("idle").getAsBoolean())return;
            if(plan.has("allow_action")&&!plan.get("allow_action").getAsBoolean())return;
            var events=Path.of(System.getProperty("aicraft.test.serverEvents","../server/fixture-server-events.jsonl"));
            if(!Files.exists(events)||!Files.readString(events).lines().anyMatch(line->{try{var row=JsonParser.parseString(line).getAsJsonObject();return row.get("stage").getAsString().equals("equipped")&&row.get("run_id").equals(plan.get("run_id"));}catch(Exception e){return false;}}))return;
            // External key drivers may consume/equip the stack before this tick.
            // Their capture clock must not depend on the remaining hand stack.
            boolean external=plan.has("action")&&plan.get("action").getAsString().equals("none");
            if(!external&&!acted&&mc.player.getMainHandItem().isEmpty())return;
            ticks++;
            if(!external&&!acted&&ticks>=100) {
                mc.setScreen(null);mc.player.setYRot(0);mc.player.setXRot(-10);
                if(!plan.has("action")||plan.get("action").getAsString().equals("use"))mc.gameMode.useItem(mc.player,InteractionHand.MAIN_HAND);
                acted=true;record("client_action_sent");
            }
            // >= retries missed render frames and failed writes; advance only on success.
            int[] captureTicks=external?new int[]{20,40,100}:new int[]{120,160,220};
            if((external||acted)&&shots<captureTicks.length&&ticks>=captureTicks[shots])capture=true;
        }catch(Exception error){System.err.println("FIXTURE_CLIENT_ERROR "+error);}
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!ENABLED||!capture)return;capture=false;var mc=Minecraft.getInstance();
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(Path.of("fixture-world-"+shots+".png"));shots++;record("world_frame_captured");
        }catch(Exception error){System.err.println("FIXTURE_CLIENT_ERROR "+error);}
    }
    private static void record(String stage)throws Exception {
        var row=new JsonObject();row.addProperty("stage",stage);row.addProperty("tick",ticks);row.add("run_id",plan.get("run_id"));
        Files.writeString(Path.of("fixture-client-events.jsonl"),row+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
}
