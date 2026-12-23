package aicraft.dynamic;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
/** Complete Display transformation, verified against serialized live entity state. */
public final class DisplayParts {
 private static ListTag v(float... values){var t=new ListTag();for(float x:values)t.add(FloatTag.valueOf(x));return t;}
 public static Entity box(ModuleScope scope,ServerLevel level,Vec3 origin,Block block,double x,double y,double z,double w,double h,double d){
  if(!(w>0&&h>0&&d>0))throw new IllegalArgumentException("Positive part dimensions required");
  var e=EntityType.BLOCK_DISPLAY.create(level);var n=new CompoundTag();var t=new CompoundTag();
  t.put("translation",v((float)x,(float)y,(float)z));t.put("scale",v((float)w,(float)h,(float)d));
  t.put("left_rotation",v(0,0,0,1));t.put("right_rotation",v(0,0,0,1));n.put("transformation",t);
  n.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));e.load(n);
  var actual=new CompoundTag();e.saveWithoutId(actual);var loaded=actual.getCompound("transformation");
  if(!loaded.equals(t))throw new IllegalStateException("Display transformation did not apply: "+loaded+" expected "+t);
  e.setPos(origin);e.setNoGravity(true);level.addFreshEntity(e);scope.track(e);return e;
 }
}
