package com.watermelon0117.aicraft.dynamic;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.CommonHooks;

/** Real server gameplay state with a non-networked connection. Never an online user. */
public final class VirtualTestPlayer extends ServerPlayer {
    private final net.minecraft.server.network.ServerGamePacketListenerImpl inputHandler;
    private static final java.util.Map<java.util.UUID,VirtualTestPlayer> actors=new java.util.HashMap<>();
    public static VirtualTestPlayer get(java.util.UUID id){return actors.get(id);}
    public static int count(){return actors.size();}
    public static boolean isTestActor(java.util.UUID id){return FixtureServerDriver.BOT.equals(id)||actors.containsKey(id);}
    private VirtualTestPlayer(ServerLevel level,java.util.UUID id) {
        super(level.getServer(), level, new GameProfile(id,"AITest"+id.toString().substring(0,8)),ClientInformation.createDefault());
        connection=new FakePlayer(level,getGameProfile()).connection;
        connection.player=this;
        var sink=connection;
        inputHandler=new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(),
            new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND),this,
            net.minecraft.server.network.CommonListenerCookie.createInitial(getGameProfile(),false));
        connection=sink; // Keep outgoing packets discarded; only input uses the real handler.
        setGameMode(GameType.SURVIVAL);
    }
    public static ServerPlayer resolve(MinecraftServer server, java.util.UUID uuid) {
        var actor=actors.get(uuid);
        if(actor!=null && actor.getServer()==server && actor.getUUID().equals(uuid) && !actor.isRemoved())return actor;
        return server.getPlayerList().getPlayer(uuid);
    }
    public static VirtualTestPlayer create(ServerLevel level,double x,double y,double z) {return create(level,FixtureServerDriver.BOT,x,y,z);}
    public static VirtualTestPlayer create(ServerLevel level,java.util.UUID id,double x,double y,double z) {
        if(level.getServer().getPlayerList().getPlayer(id)!=null)throw new IllegalStateException("Test UUID belongs to online player");
        close(id);if(actors.size()>=8)throw new IllegalStateException("Virtual actor capacity exceeded");var actor=new VirtualTestPlayer(level,id);actor.moveTo(x,y,z,0,0);
        level.addNewPlayer(actor);actors.put(id,actor);return actor;
    }
    public static void close(java.util.UUID id){var actor=actors.remove(id);if(actor!=null)actor.discard();}
    public static void close(){for(var id:java.util.List.copyOf(actors.keySet()))close(id);}
    private int lastTick=-1;
    public int age;
    @Override public void tick(){
        int now=server.getTickCount();if(lastTick==now)return;lastTick=now;age++;super.tick();
    }
    @Override public void teleportTo(double x,double y,double z){moveTo(x,y,z);}
    @Override public void teleportRelative(double x,double y,double z){moveTo(getX()+x,getY()+y,getZ()+z);}
    @Override public void teleportTo(ServerLevel level,double x,double y,double z,float yaw,float pitch){
        if(level.getServer()!=server)throw new IllegalArgumentException("Virtual actor cannot leave its server");
        if(level!=level()){
            var moved=changeDimension(new net.minecraft.world.level.portal.DimensionTransition(level,
                new net.minecraft.world.phys.Vec3(x,y,z),net.minecraft.world.phys.Vec3.ZERO,yaw,pitch,
                net.minecraft.world.level.portal.DimensionTransition.DO_NOTHING));
            if(moved!=this || level()!=level)throw new IllegalStateException("Virtual dimension transition rejected");
        }
        moveTo(x,y,z,yaw,pitch);setYHeadRot(yaw);fallDistance=0;
    }
    @Override public Entity changeDimension(net.minecraft.world.level.portal.DimensionTransition transition){
        if(transition.newLevel().getServer()!=server)throw new IllegalArgumentException("Virtual actor cannot leave its server");
        if(isRemoved() || !CommonHooks.onTravelToDimension(this,transition.newLevel().dimension()))return null;
        var previous=serverLevel();var destination=transition.newLevel();
        stopRiding();
        // Use the vanilla server-side registration lifecycle without real-client
        // respawn/attachment packets (the fake connection has no Netty channel).
        if(previous!=destination){
            previous.removePlayerImmediately(this,Entity.RemovalReason.CHANGED_DIMENSION);
            revive();setServerLevel(destination);
        }
        moveTo(transition.pos().x,transition.pos().y,transition.pos().z,transition.yRot(),transition.xRot());
        setDeltaMovement(transition.speed());setYHeadRot(transition.yRot());fallDistance=0;
        if(previous!=destination)destination.addDuringTeleport(this);
        hasChangedDimension();transition.postDimensionTransition().onTransition(this);
        if(previous!=destination)net.neoforged.neoforge.event.EventHooks.firePlayerChangedDimensionEvent(this,previous.dimension(),destination.dimension());
        return this;
    }
    @Override public boolean teleportTo(ServerLevel level,double x,double y,double z,java.util.Set<net.minecraft.world.entity.RelativeMovement> relative,float yaw,float pitch){
        if(!relative.isEmpty())throw new IllegalArgumentException("Virtual relative teleport flags need explicit scenario");
        teleportTo(level,x,y,z,yaw,pitch);return true;
    }
    public static void advance() {
        for(var actor:java.util.List.copyOf(actors.values()))try{actor.advanceOne();}catch(Exception error){close(actor.getUUID());System.err.println("VIRTUAL_PLAYER_TICK_FAILED "+actor.getUUID()+" "+error);}
    }
    public void advanceOne() {
        if(isRemoved())return;
        serverLevel().getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.POST_TELEPORT,
            new net.minecraft.world.level.ChunkPos(blockPosition()),3,getId());
        tick();
        doTick();
    }
    public void useHeldItem() {
        gameMode.useItem(this,level(),getMainHandItem(),InteractionHand.MAIN_HAND);
    }
    /** Simulate the vanilla client command through the server packet handler. */
    public void inputSneak(boolean down) {
        if(isShiftKeyDown()==down)return;
        inputHandler.handlePlayerCommand(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(this,
            down?net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY:
                 net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
        if(isShiftKeyDown()!=down)throw new IllegalStateException("Virtual sneak packet was not applied");
    }
    public void attackTarget(Entity target) {
        if(target==null || target.level()!=level() || distanceToSqr(target)>36)
            throw new IllegalArgumentException("Missing/out-of-range virtual attack target");
        attack(target);resetAttackStrengthTicker();
    }
}

