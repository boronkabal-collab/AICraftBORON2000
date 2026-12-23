package com.watermelon0117.aicraft.generated;
import com.watermelon0117.aicraft.abilities.*;
import com.watermelon0117.aicraft.init.*;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import java.util.*;
public class GeneratedBlockEntity extends BlockEntity {
    public ItemStack blueprint=ItemStack.EMPTY;
    public CompoundTag memory=new CompoundTag();
    public UUID owner;
    public BlockPos linked;
    public int signal;
    private boolean powered;
    public GeneratedBlockEntity(BlockPos pos,BlockState state){super(BlockEntityInit.GENERATED_BE.get(),pos,state);}
    public void initialize(ItemStack stack,Player player) {
        blueprint=stack.copyWithCount(1);owner=player.getUUID();
        memory.putInt("facing",player.getDirection().get2DDataValue());
        refreshDesign();
        var design=GeneratedDesign.read(blueprint);
        if(design==null || design.rules.stream().noneMatch(r->r.operation.equals("teleport_link"))){fire("place",player,null);sync();return;}
        String key="aicraftPair:"+MainItem.getID(stack);
        CompoundTag pending=player.getPersistentData().getCompound(key);
        if(pending.contains("pos")&&pending.getString("dimension").equals(level.dimension().location().toString())) {
            BlockPos other=BlockPos.of(pending.getLong("pos"));
            if(!other.equals(worldPosition)&&other.distSqr(worldPosition)<=128*128&&level.hasChunkAt(other)&&level.getBlockEntity(other) instanceof GeneratedBlockEntity partner
                    &&owner.equals(partner.owner)&&Objects.equals(MainItem.getID(partner.blueprint),MainItem.getID(blueprint))&&partner.linked==null){
                linked=other;partner.linked=worldPosition;partner.sync();player.getPersistentData().remove(key);
            }else remember(player,key);
        }else remember(player,key);
        fire("place",player,null);sync();
    }
    private void remember(Player p,String key){CompoundTag t=new CompoundTag();t.putLong("pos",worldPosition.asLong());t.putString("dimension",level.dimension().location().toString());p.getPersistentData().put(key,t);}
    public boolean fire(String event,Player actor,LivingEntity target){if(!(level instanceof ServerLevel server))return false;refreshDesign();Player p=actor!=null?actor:owner==null?null:server.getPlayerByUUID(owner);
        boolean result=com.watermelon0117.aicraft.nativecode.NativeRuntime.has(blueprint)
            ?com.watermelon0117.aicraft.nativecode.NativeRuntime.run(event,blueprint,server,p,target,Vec3.atCenterOf(worldPosition),this)
            :ScriptRuntime.run(GeneratedDesign.read(blueprint),event,memory,server,p,target,Vec3.atCenterOf(worldPosition),this);if(result)sync();return result;}
    public void tick(){if(!(level instanceof ServerLevel server))return;refreshDesign();var design=GeneratedDesign.read(blueprint);if(design==null)return;
        boolean now=level.hasNeighborSignal(worldPosition);if(now!=powered&&(now||design.rules.stream().anyMatch(r->r.operation.equals("door")))){for(int i=0;i<design.rules.size();i++)if(design.rules.get(i).event.equals("redstone")&&design.rules.get(i).operation.equals("door"))memory.remove("t"+i);fire("redstone",null,null);}powered=now;
        if(level.getGameTime()%10==0)fire("timer",null,null);
        if(level.getGameTime()%20==0&&(com.watermelon0117.aicraft.nativecode.NativeRuntime.has(blueprint)||design.rules.stream().anyMatch(r->r.event.equals("nearby")))) {
            double radius=design.rules.stream().filter(r->r.event.equals("nearby")).mapToDouble(r->r.radius).max().orElse(3);
            var targets=server.getEntitiesOfClass(LivingEntity.class,new AABB(worldPosition).inflate(radius),e->e.isAlive()).stream().limit(16).toList();
            if(!targets.isEmpty())fire("nearby",null,targets.getFirst());
        }
    }
    public void setSignal(int amount){if(signal==amount)return;signal=amount;sync();level.updateNeighborsAt(worldPosition,getBlockState().getBlock());}
    private void refreshDesign(){
        var resolved=GeneratedDesign.read(blueprint);if(resolved==null)return;
        String raw=MainItem.getAICraftData(blueprint).getString("generatedDesign");
        var original=raw.isBlank()?null:AbilityProgram.JSON.fromJson(raw,GeneratedDesign.class);
        if(original!=null&&resolved.revision<=original.revision)return;
        int facing=memory.getInt("facing");memory=new CompoundTag();memory.putInt("facing",facing);
        resolved.apply(blueprint);
        if(resolved.rules.stream().noneMatch(r->r.operation.equals("teleport_link")))linked=null;
        if(resolved.rules.stream().noneMatch(r->r.operation.equals("signal")))setSignal(0);
        sync();
    }
    public boolean setOpen(boolean open){
        if(memory.getBoolean("open")==open)return false;
        if(!open){var shape=GeneratedBlock.shape(GeneratedDesign.read(blueprint),false,memory.getInt("facing"));
            if(!level.isUnobstructed(null,shape.move(worldPosition.getX(),worldPosition.getY(),worldPosition.getZ())))return false;}
        memory.putBoolean("open",open);sync();return true;
    }
    public boolean serveFood(Player player,GeneratedDesign design){
        int used=MainItem.getAICraftData(blueprint).getInt("servingsUsed");
        if(used>=design.foodServings||design.foodNutrition<=0||!player.getFoodData().needsFood())return false;
        int food=player.getFoodData().getFoodLevel();
        player.getFoodData().setFoodLevel(Math.min(20,food+design.foodNutrition));
        player.getFoodData().setSaturation(Math.min(player.getFoodData().getFoodLevel(),player.getFoodData().getSaturationLevel()+design.foodSaturation));
        var root=blueprint.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        var data=root.getCompound("aicraft");data.putInt("servingsUsed",used+1);root.put("aicraft",data);
        blueprint.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(root));sync();return true;
    }
    public String status(){var design=GeneratedDesign.read(blueprint);if(design==null)return "";var lines=new ArrayList<String>();
        if(design.rules.stream().anyMatch(r->r.operation.equals("door")))lines.add(memory.getBoolean("open")?"Открыто":"Закрыто");
        if(design.rules.stream().anyMatch(r->r.operation.equals("feed_food")))lines.add("Порций: "+Math.max(0,design.foodServings-MainItem.getAICraftData(blueprint).getInt("servingsUsed"))+" · Shift+ПКМ — поесть");
        if(design.rules.stream().anyMatch(r->r.variable.equals("charge")&&(r.operation.equals("add")||r.operation.equals("set")||r.condition.startsWith("state_"))))lines.add("Заряд: "+(int)memory.getDouble("charge"));
        if(design.rules.stream().anyMatch(r->r.operation.equals("teleport_link")))lines.add("Связь: "+(linked==null?"нет":"установлена"));
        return String.join(" · ",lines);
    }
    public boolean teleportLinked(Player actor,LivingEntity target,GeneratedDesign.Rule rule){
        if(linked==null||!level.hasChunkAt(linked)||!(level.getBlockEntity(linked) instanceof GeneratedBlockEntity partner)
            ||!worldPosition.equals(partner.linked)||!Objects.equals(MainItem.getID(blueprint),MainItem.getID(partner.blueprint)))return false;
        List<LivingEntity> targets=rule.target.equals("owner")?(actor==null?List.of():List.of(actor)):rule.target.equals("target")?(target==null?List.of():List.of(target)):
            level.getEntitiesOfClass(LivingEntity.class,new AABB(worldPosition).inflate(rule.radius),e->e.isAlive()&&(!(e instanceof Player p)||p==actor||actor!=null&&actor.canHarmPlayer(p))).stream().limit(16).toList();
        boolean moved=false;
        for(var entity:targets){CompoundTag data=entity.getPersistentData();if(data.getLong("aicraftGateCooldown")>level.getGameTime())continue;
            for(int dy=0;dy<=3;dy++) {boolean done=false;for(int dx=-2;dx<=2&&!done;dx++)for(int dz=-2;dz<=2&&!done;dz++){
                BlockPos pos=linked.offset(dx,dy,dz);Vec3 destination=Vec3.atBottomCenterOf(pos);
                if(level.hasChunkAt(pos)&&level.getWorldBorder().isWithinBounds(pos)&&level.getFluidState(pos).isEmpty()&&level.getBlockState(pos.below()).isCollisionShapeFullBlock(level,pos.below())
                  &&level.noCollision(entity,entity.getBoundingBox().move(destination.subtract(entity.position())))&&entity.randomTeleport(destination.x,destination.y,destination.z,true)){
                    entity.resetFallDistance();data.putLong("aicraftGateCooldown",level.getGameTime()+Math.max(40,rule.cooldown));moved=true;done=true;
                }
            }if(done)break;}
        }return moved;
    }
    public void sync(){setChanged();if(level!=null)level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),3);}
    @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider registries){super.saveAdditional(tag,registries);if(!blueprint.isEmpty())tag.put("blueprint",blueprint.save(registries));tag.put("scriptMemory",memory.copy());if(owner!=null)tag.putUUID("owner",owner);if(linked!=null)tag.putLong("linked",linked.asLong());tag.putInt("signal",signal);tag.putBoolean("powered",powered);}
    @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider registries){super.loadAdditional(tag,registries);blueprint=tag.contains("blueprint")?ItemStack.parseOptional(registries,tag.getCompound("blueprint")):ItemStack.EMPTY;memory=tag.getCompound("scriptMemory");owner=tag.hasUUID("owner")?tag.getUUID("owner"):null;linked=tag.contains("linked")?BlockPos.of(tag.getLong("linked")):null;signal=tag.getInt("signal");powered=tag.getBoolean("powered");}
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries){CompoundTag tag=new CompoundTag();saveAdditional(tag,registries);return tag;}
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
}
