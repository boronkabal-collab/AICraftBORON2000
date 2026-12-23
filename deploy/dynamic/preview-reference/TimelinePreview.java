package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.client.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
/** Six ordered samples of the SAME isolated production simulation, per camera. */
public final class TimelinePreview {
 private TimelinePreview(){}
 public interface Scene extends AutoCloseable {
  void reset();
  void tick();
  void draw(PoseStack pose);
  default void close(){}
 }
 public static void install(ClientModuleScope scope,String request,String version,int[] ticks,float scale,Scene scene){
  if(ticks.length!=6 || ticks[0]!=0 || !Float.isFinite(scale) || scale<=0)throw new IllegalArgumentException("Six samples starting at zero and positive scale required");
  final int[] samples=ticks.clone();
  for(int i=1;i<6;i++)if(samples[i]<=samples[i-1] || samples[i]>2400)throw new IllegalArgumentException("Strictly increasing sample ticks, at most 2400");
  final int[] view={0};
  OwnerVisualCapture.install(scope,request,version,pose->{
   int camera=view[0]++; scene.reset();int age=0;
   try{
   // Cancel the outer box rotation for sheet layout. Each cell has identical camera.
   pose.mulPose(Axis.YP.rotationDegrees(-new float[]{0,47,90}[camera]));
   pose.mulPose(Axis.XP.rotationDegrees(-22));
   // Native box origin is (160,180); center the two-row sheet at pixel y=128.
   pose.translate(0,.52,0);
   for(int i=0;i<6;i++){
    while(age<samples[i]){scene.tick();age++;}
    pose.pushPose();try{
     pose.translate((i%3-1)*1.04, i<3?.65:-.55,0);
     pose.mulPose(Axis.XP.rotationDegrees(22));
     pose.mulPose(Axis.YP.rotationDegrees(new float[]{0,47,90}[camera]));
     pose.scale(scale,scale,scale);scene.draw(pose);
     scope.minecraft().renderBuffers().bufferSource().endBatch();
    }finally{pose.popPose();}
    // Harness-owned timing labels describe sampled simulation ticks, not wall time.
    // Draw outside the scene transform so production geometry stays untouched.
    pose.pushPose();try{
     pose.translate((i%3-1)*1.04-.45, (i<3?.65:-.55)-.49,.1);
     pose.scale(.01f,-.01f,.01f);
     var mc=scope.minecraft();
     String label=samples[i]+"t "+String.format(java.util.Locale.ROOT,"%.2fs",samples[i]/20.0);
     mc.font.drawInBatch(label,0,0,0xFFFFFFFF,false,pose.last().pose(),
      mc.renderBuffers().bufferSource(),net.minecraft.client.gui.Font.DisplayMode.NORMAL,0,15728880);
     mc.renderBuffers().bufferSource().endBatch();
    }finally{pose.popPose();}
   }
   }finally{scene.close();}
  });
  scope.onClose(()->{try{scene.close();}catch(Exception e){throw new IllegalStateException(e);}});
 }
}
