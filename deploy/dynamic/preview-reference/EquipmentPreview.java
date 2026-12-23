package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.client.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import com.mojang.math.Axis;
/** Detached mannequin, real PlayerRenderer and production equipment layers. */
public final class EquipmentPreview {
 private EquipmentPreview(){}
 public static void install(ClientModuleScope scope,String request,String version,ItemStack item,EquipmentSlot slot){
  if(item.isEmpty())throw new IllegalArgumentException("Equipment preview needs actual target stack");
  final RemotePlayer[] mannequin={null};final int[] frame={0};
  OwnerVisualCapture.install(scope,request,version,pose->{
   var mc=Minecraft.getInstance();if(mc.level==null)throw new IllegalStateException("Client level unavailable");
   if(mannequin[0]==null){
    mannequin[0]=new RemotePlayer(mc.level,new GameProfile(UUID.nameUUIDFromBytes(("EquipmentPreview:"+request).getBytes(java.nio.charset.StandardCharsets.UTF_8)),"PreviewActor"));
    mannequin[0].setItemSlot(slot,item.copy());
   }
   var actor=mannequin[0];int sheet=frame[0]++;
   // Two complete actors per image, six attachment views overall.
   pose.mulPose(Axis.YP.rotationDegrees(-new float[]{0,47,90}[sheet]));
   pose.mulPose(Axis.XP.rotationDegrees(-22));
   for(int cell=0;cell<2;cell++){
    int view=sheet*2+cell;
    actor.setShiftKeyDown(view>=4);
    actor.setPose(view>=4?Pose.CROUCHING:Pose.STANDING);
    actor.yBodyRot=actor.yBodyRotO=0;
    actor.yHeadRot=actor.yHeadRotO=view==2?80:view==3?-80:0;
    actor.setXRot(view==2?30:view==3?-25:0);actor.xRotO=actor.getXRot();
    pose.pushPose();try{
     pose.translate(cell==0?-.8:.8,.02,0);
     pose.mulPose(Axis.XP.rotationDegrees(12));
     pose.mulPose(Axis.YP.rotationDegrees(new float[]{0,180,90,-90,45,-45}[view]));
     pose.scale(.80f,.80f,.80f);
     mc.getEntityRenderDispatcher().render(actor,0,0,0,0,1,pose,mc.renderBuffers().bufferSource(),15728880);
     mc.renderBuffers().bufferSource().endBatch();
    }finally{pose.popPose();}
   }
  });
  scope.onClose(()->mannequin[0]=null);
 }
}
