package com.watermelon0117.aicraft.dynamic.client;
import java.util.*;
import java.util.function.Consumer;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;
public final class ClientModuleScope implements AutoCloseable {
 private final String target;
 private final String generation;
 private final List<Runnable> cleanup=new ArrayList<>();
 private final List<Task> tasks=new ArrayList<>();
 private boolean active,closed;private long tick;
 private String previewOwner="";
 private JsonObject captureManifest;
 void captureManifest(JsonObject manifest){captureManifest=manifest.deepCopy();}
 JsonObject captureManifest(){return captureManifest;}
 private String supersededBy;
 void previewOwner(String owner){previewOwner=owner;}
 private record Task(long due,Runnable action) {}
 ClientModuleScope(String target,String generation){this.target=target;this.generation=Objects.requireNonNullElse(generation,"unknown");}
 public Minecraft minecraft(){return Minecraft.getInstance();}
 public String targetKey(){return target;}
 /** Identity of this module version: artifact digest prefix plus declared version. */
 public String generation(){return generation;}
 /** Generation that replaced this scope, or null when closed by unload or failure. */
 public String supersededBy(){return supersededBy;}
 public boolean isActive(){return active&&!closed;}
 private void requireOpen(){if(closed||!minecraft().isSameThread())throw new IllegalStateException("Client scope requires open scope on render thread");}
 public void onClose(Runnable action){requireOpen();cleanup.add(Objects.requireNonNull(action));}
 public <E extends Event> void listen(Class<E> type,Consumer<E> handler) {
  requireOpen();boolean preview=handler.getClass().getName().startsWith("aicraft.dynamic.PreviewBox");
  Consumer<E> guarded=event->{
   if(preview&&(minecraft().player==null||!minecraft().player.getStringUUID().equals(previewOwner)))return;
   // Offscreen previews restore their framebuffer/projection and may run with a
   // menu open. Completion belongs to the capture, never to a wall-clock lease.
   if(isActive()&&minecraft().isSameThread())guard(()->handler.accept(event));
  };
  NeoForge.EVENT_BUS.addListener(type,guarded);cleanup.add(()->NeoForge.EVENT_BUS.unregister(guarded));
 }
 public void later(int ticks,Runnable action){requireOpen();PreviewIsolation.requireLive("deferred live tasks");tasks.add(new Task(tick+Math.max(1,ticks),Objects.requireNonNull(action)));}
 public void every(int ticks,Runnable action){later(ticks,new Runnable(){public void run(){action.run();if(isActive())later(ticks,this);}});}
 public void sendToServer(String channel,JsonObject data) {
  PreviewIsolation.requireLive("gameplay packets");
  requireOpen();if(!isActive())return;
  com.watermelon0117.aicraft.dynamic.LocalModuleBridge.validate(channel,data);
  var server=minecraft().getSingleplayerServer();var player=minecraft().player;
   if(player==null)return;
   if(server==null){var message=new JsonObject();message.addProperty("target",target);message.addProperty("channel",channel);message.add("data",data);com.watermelon0117.aicraft.network.PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.DynamicWirePacket("message",message.toString()));return;}
  var id=player.getUUID();var copy=data.deepCopy();
  server.execute(()->com.watermelon0117.aicraft.dynamic.DynamicModules.clientMessage(server,id,target,channel,copy));
 }
 void activate(){requireOpen();active=true;}
 /** Stop listeners and tasks without releasing resources; used while a replacement switches in. */
 void deactivate(){active=false;}
 /** Resume a deactivated scope; rollback path when the replacement fails to switch. */
 void reactivate(){if(!closed){active=true;}}
 /** Close and record which generation superseded this one, so cleanup can spare its resources. */
 void closeSuperseded(String newGeneration){supersededBy=newGeneration;close();}
 void guard(Runnable action){try{action.run();}catch(Exception|LinkageError|AssertionError e){ClientDynamicModules.fail(target,e);}}
 void tick(){if(!isActive())return;tick++;var ready=new ArrayList<Task>();for(var it=tasks.iterator();it.hasNext();){var t=it.next();if(t.due<=tick){ready.add(t);it.remove();}}for(var t:ready)if(isActive())guard(t.action);}
 @Override public void close(){if(closed)return;deactivate();closed=true;tasks.clear();for(int i=cleanup.size()-1;i>=0;i--)try{cleanup.get(i).run();}catch(Exception|LinkageError|AssertionError e){System.err.println("AICRAFT_CLIENT_CLEANUP "+e);}cleanup.clear();}
}
