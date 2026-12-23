package com.watermelon0117.aicraft.dynamic;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Tracks registrations and tasks so a replaced plugin stops completely.
 *
 * <p>Each scope carries the {@link #generation() generation} (module version and artifact
 * digest) of the mechanic it owns. Resources with global names — files, scoreboard tags,
 * named entities — should embed the generation so the closing owner only ever frees its
 * own resources and cannot delete a resource that a newer generation now owns. When a
 * scope is closed because a newer generation replaced it, {@link #supersededBy()} reports
 * that generation inside {@link #onClose(Runnable)} callbacks. Arbitrary module Java can
 * still cause side effects outside this scope; full transactionality of such code is not
 * promised.</p>
 */
public final class ModuleScope implements AutoCloseable {
    private final MinecraftServer server;
    private final String target;
    private final String generation;
    private final UUID testActor;
    private final List<Runnable> cleanup=new ArrayList<>();
    private final List<Task> tasks=new ArrayList<>();
    private boolean active,closed;
    private String supersededBy;
    private record Task(long due,Runnable action) {}
    ModuleScope(MinecraftServer server,String target,String generation){this(server,target,generation,null);}
    ModuleScope(MinecraftServer server,String target,String generation,UUID testActor){this.server=server;this.target=target;this.generation=Objects.requireNonNullElse(generation,"unknown");this.testActor=testActor;}
    public MinecraftServer server(){return server;}
    public String targetKey(){return target;}
    /** Identity of this module version: artifact digest prefix plus declared version. */
    public String generation(){return generation;}
    /** Generation that replaced this scope, or null when closed by unload or failure. */
    public String supersededBy(){return supersededBy;}
    public boolean owns(ItemStack stack){return target.equals(DynamicModules.targetKey(stack));}
    public boolean isActive(){return active&&!closed;}
    private void requireOpen(){if(closed)throw new IllegalStateException("Module scope is closed");if(!server.isSameThread())throw new IllegalStateException("Module scope requires server thread");}
    public void onClose(Runnable action){requireOpen();cleanup.add(Objects.requireNonNull(action));}
    public <T extends Entity> T track(T entity){
        if(testActor!=null&&entity instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon)entity.setSilent(true);
        onClose(()->{if(!entity.isRemoved())entity.discard();});return entity;
    }
    public <E extends Event> void listen(Class<E> type,Consumer<E> handler) {
        requireOpen();
        Consumer<E> guarded=event->{
            if(testActor!=null&&event instanceof net.neoforged.neoforge.event.entity.EntityEvent ee&&ee.getEntity() instanceof net.minecraft.world.entity.player.Player p&&!testActor.equals(p.getUUID()))return;
            if(testActor==null&&event instanceof net.neoforged.neoforge.event.entity.EntityEvent ee&&ee.getEntity() instanceof net.minecraft.world.entity.player.Player p&&VirtualTestPlayer.isTestActor(p.getUUID())&&DynamicModules.hasTestTarget(target))return;
            if(isActive()&&server.isSameThread())guard(()->handler.accept(event));};
        NeoForge.EVENT_BUS.addListener(type,guarded);
        cleanup.add(()->NeoForge.EVENT_BUS.unregister(guarded));
    }
    public void sendClient(net.minecraft.server.level.ServerPlayer player,String channel,com.google.gson.JsonObject data) {
        requireOpen();if(!isActive()||(testActor!=null&&!testActor.equals(player.getUUID())))return;
        if(testActor==null&&VirtualTestPlayer.isTestActor(player.getUUID())&&DynamicModules.hasTestTarget(target))return;
        if(server.isDedicatedServer())RemoteModules.message(player,target,channel,data);
        else LocalModuleBridge.send(player.getUUID(),target,channel,data);
    }
    public void later(int ticks,Runnable action){requireOpen();tasks.add(new Task((long)server.getTickCount()+Math.max(1,ticks),Objects.requireNonNull(action)));}
    public void every(int ticks,Runnable action){requireOpen();int interval=Math.max(1,ticks);later(interval,new Runnable(){public void run(){action.run();if(isActive())later(interval,this);}});}
    private void guard(Runnable action){try{action.run();}catch(Exception|LinkageError|AssertionError error){DynamicModules.failFor(target,testActor!=null,error);}}
    void activate(){requireOpen();active=true;}
    /** Stop listeners and tasks without releasing resources; used while a replacement switches in. */
    void deactivate(){active=false;}
    /** Resume a deactivated scope; rollback path when the replacement fails to switch. */
    void reactivate(){if(!closed)active=true;}
    /** Close and record which generation superseded this one, so cleanup can spare its resources. */
    void closeSuperseded(String newGeneration){supersededBy=newGeneration;close();}
    void tick(){
        if(!isActive())return;
        List<Task> ready=new ArrayList<>();long now=server.getTickCount();
        for(var it=tasks.iterator();it.hasNext();){var task=it.next();if(task.due<=now){ready.add(task);it.remove();}}
        for(var task:ready){if(!isActive())break;guard(task.action);}
    }
    @Override public void close(){
        if(closed)return;active=false;closed=true;tasks.clear();
        for(int i=cleanup.size()-1;i>=0;i--)try{cleanup.get(i).run();}catch(Exception|LinkageError|AssertionError error){System.err.println("AICRAFT_DYNAMIC_CLEANUP "+error);}
        cleanup.clear();
    }
}
