package com.watermelon0117.aicraft.dynamic;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.LeftClickBlock;
import net.neoforged.neoforge.event.level.BlockEvent;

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
    public static void close(java.util.UUID id){
        var actor=actors.remove(id);
        if(actor!=null)try{actor.cancelMining();}finally{actor.discard();}
    }
    public static void close(){for(var id:java.util.List.copyOf(actors.keySet()))close(id);}
    private int lastTick=-1;
    public int age;
    @Override public void tick(){
        int now=server.getTickCount();if(lastTick==now)return;lastTick=now;age++;
        if(mining!=null)updateMiningGround();
        super.tick();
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
    private static final class MiningHold {
        final ServerLevel level;
        final BlockPos pos;
        final Direction face;
        final BlockState state;
        final int firstTick;
        final int duration;
        ItemStack tool;
        float progress;

        MiningHold(ServerLevel level, BlockHitResult hit, BlockState state, int firstTick, int duration) {
            this.level=level;this.pos=hit.getBlockPos().immutable();this.face=hit.getDirection();
            this.state=state;this.firstTick=firstTick;this.duration=duration;
        }
    }

    private MiningHold mining;
    private Action miningPacket;
    private LeftClickBlock miningClick;
    private BlockEvent.BreakEvent miningBreak;
    private int miningSequence;

    private void updateMiningGround() {
        // Unlike a real client this actor sends no movement packets. Check actual collision support
        // at its feet using the same slice Entity.checkSupportingBlock uses, not a forced ground flag.
        var box=getBoundingBox();
        var feet=new AABB(box.minX,box.minY-1.0E-6,box.minZ,box.maxX,box.minY,box.maxZ);
        setOnGround(!getAbilities().flying && !isPassenger() && serverLevel().findSupportingBlock(this,feet).isPresent());
    }

    private BlockHitResult miningHit() {
        double reach=blockInteractionRange();
        if(!isAlive() || gameMode.getGameModeForPlayer()!=GameType.SURVIVAL || !Double.isFinite(reach) || reach<=0 || reach>64
                || !(pick(reach,1.0F,false) instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)
            throw new IllegalStateException("No reachable block under virtual player's crosshair");
        var level=serverLevel();var pos=hit.getBlockPos();
        if(!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos) || !canInteractWithBlock(pos,0)
                || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(this,pos)
                || blockActionRestricted(level,pos,gameMode.getGameModeForPlayer()) || level.getBlockState(pos).isAir())
            throw new IllegalStateException("Virtual mining target is unavailable or protected");
        return hit;
    }

    // Remember the actual event object so its final cancellation state is visible after dispatch.
    void observeMiningClick(LeftClickBlock event) {
        if(mining!=null && miningPacket!=null && event.getAction()==LeftClickBlock.Action.convert(miningPacket)
                && event.getLevel()==mining.level && event.getPos().equals(mining.pos)) miningClick=event;
    }

    void observeMiningBreak(BlockEvent.BreakEvent event) {
        if(mining!=null && (miningPacket==Action.START_DESTROY_BLOCK || miningPacket==Action.STOP_DESTROY_BLOCK)
                && event.getLevel()==mining.level && event.getPos().equals(mining.pos)) miningBreak=event;
    }

    private void miningAction(Action action, MiningHold hold, Direction face) {
        miningClick=null;miningBreak=null;miningPacket=action;
        try {
            inputHandler.handlePlayerAction(new ServerboundPlayerActionPacket(action,hold.pos,face,++miningSequence));
        } finally { miningPacket=null; }
    }

    private boolean miningFinished(MiningHold hold) {
        return miningBreak!=null && !miningBreak.isCanceled() && serverLevel()==hold.level
                && hold.level.getBlockState(hold.pos).getBlock()!=hold.state.getBlock();
    }

    /** Start exactly one target. Returns true only for an observed vanilla instant break. */
    boolean startMining(int now, int duration) {
        if(mining!=null || duration<1 || duration>100)throw new IllegalArgumentException("Invalid or overlapping mining hold");
        var hit=miningHit();var level=serverLevel();var state=level.getBlockState(hit.getBlockPos());
        var hold=new MiningHold(level,hit,state,now,duration);
        mining=hold;
        updateMiningGround();
        miningAction(Action.START_DESTROY_BLOCK,hold,hold.face);
        if(miningClick==null || miningClick.isCanceled())throw miningFailure("Vanilla START was denied");
        if(miningFinished(hold)){mining=null;return true;}
        if(miningBreak!=null)throw miningFailure("Vanilla instant break was denied");
        if(hold.duration==1)throw miningFailure("Mining hold ended before the target block broke");
        // Observe the equipped stack after NeoForge's START callbacks have run.
        hold.tool=getMainHandItem().copy();
        return false;
    }

    /** Advance one held tick; STOP is never sent before vanilla progress has reached completion. */
    boolean continueMining(int now) {
        var hold=mining;
        if(hold==null)return false;
        int elapsed=now-hold.firstTick;
        if(elapsed<=0)return false;
        if(elapsed>=hold.duration)throw miningFailure("Mining hold ended before the target block broke");
        if(serverLevel()!=hold.level || !ItemStack.isSameItemSameComponents(getMainHandItem(),hold.tool))
            throw miningFailure("Virtual mining actor changed level or held item");
        var hit=miningHit();
        if(!hit.getBlockPos().equals(hold.pos) || hold.level.getBlockState(hold.pos)!=hold.state)
            throw miningFailure("Virtual mining lost its original target");
        updateMiningGround();
        float speed=hold.state.getDestroyProgress(this,hold.level,hold.pos);
        if(!Float.isFinite(speed) || speed<=0)throw miningFailure("Target cannot be mined with the current tool");
        hold.progress+=speed; // Same accumulation as on the vanilla client after the initial press.
        if(hold.progress>=1.0F && speed*(elapsed+1)>=1.0F){
            // Vanilla may defer a premature STOP and keep digging after release; never request that path.
            miningAction(Action.STOP_DESTROY_BLOCK,hold,hit.getDirection());
            if(miningClick==null || miningClick.isCanceled() || !miningFinished(hold))
                throw miningFailure("Vanilla STOP did not break the original target");
            mining=null;
            return true;
        }
        if(elapsed==hold.duration-1)throw miningFailure("Mining hold ended before the target block broke");
        return false;
    }

    private IllegalStateException miningFailure(String reason) {
        cancelMining();
        return new IllegalStateException(reason);
    }

    void cancelMining() {
        var hold=mining;
        // ABORT is sent to the original target only, never to a coordinate in a different dimension.
        try {
            if(hold!=null && !isRemoved() && serverLevel()==hold.level)
                miningAction(Action.ABORT_DESTROY_BLOCK,hold,hold.face);
        } finally { mining=null;miningClick=null;miningBreak=null; }
    }

    public void attackTarget(Entity target) {
        if(target==null || target.level()!=level() || distanceToSqr(target)>36)
            throw new IllegalArgumentException("Missing/out-of-range virtual attack target");
        attack(target);resetAttackStrengthTicker();
    }
}

