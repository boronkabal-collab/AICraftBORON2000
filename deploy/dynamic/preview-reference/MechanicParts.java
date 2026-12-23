package aicraft.dynamic;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Small optional production components; no test behavior or automatic wish substitution. */
public final class MechanicParts {
 private MechanicParts(){}
 public static final class Cooldowns<K> {
  private final Map<K,Long> next=new HashMap<>();
  public boolean ready(K key,long tick,int delay){
   if(delay<0)throw new IllegalArgumentException("Negative cooldown");
   if(tick<next.getOrDefault(key,Long.MIN_VALUE))return false;
   next.put(key,tick+delay);return true;
  }
  public void forget(K key){next.remove(key);}
  public long remaining(K key,long tick){Long until=next.get(key);return until==null?0:Math.max(0,until-tick);}
  public void clear(){next.clear();}
 }
 public static boolean powered(ServerLevel level,BlockPos pos){return level.hasNeighborSignal(pos);}
 /** Normal food data, with caller-controlled consumption and per-stack charges. */
 public static void feed(Player player,int nutrition,float saturationModifier) {
  if(nutrition<0||nutrition>20||!Float.isFinite(saturationModifier)||saturationModifier<0||saturationModifier>1)
   throw new IllegalArgumentException("Invalid food values");
  player.getFoodData().eat(nutrition,saturationModifier);
 }
 /** Shared owned lifecycle for projectiles and placed objects. Vanilla collision
  * and damage behavior belong to the supplied entity; no fake hit simulation. */
 public static <T extends net.minecraft.world.entity.Entity> T spawn(
    com.watermelon0117.aicraft.dynamic.ModuleScope scope,ServerLevel level,T entity,Vec3 position,Vec3 velocity,int lifetimeTicks) {
  if(lifetimeTicks<1||lifetimeTicks>72000||!Double.isFinite(velocity.lengthSqr())||velocity.lengthSqr()>256)
   throw new IllegalArgumentException("Invalid bounded entity lifetime/velocity");
  entity.setPos(position);entity.setDeltaMovement(velocity);
  if(!level.addFreshEntity(entity))throw new IllegalStateException("Entity registration failed");
  scope.track(entity);scope.later(lifetimeTicks,entity::discard);return entity;
 }
 /** Scoped pulse loop for placed devices. No unmanaged scheduler or leaked work. */
 public static void pulse(com.watermelon0117.aicraft.dynamic.ModuleScope scope,
     net.minecraft.world.entity.Entity anchor,int intervalTicks,int lifetimeTicks,Runnable action) {
  if(intervalTicks<1||lifetimeTicks<1||lifetimeTicks>72000)throw new IllegalArgumentException("Invalid pulse bounds");
  scope.later(intervalTicks,new Runnable(){
   int elapsed;
   public void run(){
    elapsed+=intervalTicks;
    if(elapsed>lifetimeTicks||!scope.isActive()||!anchor.isAlive()||anchor.isRemoved())return;
    action.run();
    if(elapsed+intervalTicks<=lifetimeTicks&&scope.isActive()&&!anchor.isRemoved())scope.later(intervalTicks,this);
   }
  });
 }
 /** Per-stack bounded charges, never global across owners or copies. */
 public static boolean spend(com.watermelon0117.aicraft.nativecode.NativeContext context,String key,int limit) {
  if(limit<1)throw new IllegalArgumentException("Positive charge limit required");
  var state=context.state();int used=Math.max(0,state.getInt(key));
  if(used>=limit)return false;
  state.putInt(key,used+1);context.saveState(state);return true;
 }
 /** Clamp pull speed; callers select and bound their own targets/lifetime. */
 public static void pull(net.minecraft.world.entity.Entity target,Vec3 center,double speed) {
  if(!Double.isFinite(speed)||speed<0||speed>4)throw new IllegalArgumentException("Invalid pull speed");
  Vec3 delta=center.subtract(target.position());
  target.setDeltaMovement(delta.normalize().scale(Math.min(speed,delta.length())));target.hurtMarked=true;
 }
 public static LivingEntity nearest(ServerLevel level,Vec3 origin,double range,UUID owner,
                                   java.util.function.Predicate<LivingEntity> eligible) {
  if(!Double.isFinite(range)||range<=0||range>128)throw new IllegalArgumentException("Invalid target radius");
  return level.getEntitiesOfClass(LivingEntity.class,new AABB(origin,origin).inflate(range),e->
   e.isAlive()&&!e.isRemoved()&&!e.getUUID().equals(owner)&&!(e instanceof Player p&&p.isSpectator())
   &&e.position().distanceToSqr(origin)<=range*range&&eligible.test(e)).stream()
   .min(java.util.Comparator.comparingDouble(e->e.position().distanceToSqr(origin))).orElse(null);
 }
 public static List<LivingEntity> forwardTargets(ServerLevel level,Vec3 origin,Vec3 direction,
       double range,double minimumDot,UUID excludedOwner){
  if(!Double.isFinite(range)||range<=0||!Double.isFinite(minimumDot)||minimumDot< -1||minimumDot>1||direction.lengthSqr()<1e-8)
   throw new IllegalArgumentException("Invalid forward-cone bounds");
  Vec3 forward=direction.normalize();
  return level.getEntitiesOfClass(LivingEntity.class,new AABB(origin,origin).inflate(range),e->{
   if(!e.isAlive()||e.isRemoved()||e.getUUID().equals(excludedOwner)||e instanceof Player p&&p.isSpectator())return false;
   Vec3 delta=e.position().add(0,e.getBbHeight()*.5,0).subtract(origin);
   return delta.lengthSqr()<=range*range&&(delta.lengthSqr()<1e-8||delta.normalize().dot(forward)>=minimumDot);
  });
 }
 public static void push(LivingEntity target,Vec3 direction,double horizontal,double lift){
  if(!Double.isFinite(horizontal)||!Double.isFinite(lift)||horizontal<0)throw new IllegalArgumentException("Invalid impulse");
  var flat=new Vec3(direction.x,0,direction.z).normalize().scale(horizontal);
  target.setDeltaMovement(target.getDeltaMovement().add(flat.x,lift,flat.z));target.hurtMarked=true;
 }
}
