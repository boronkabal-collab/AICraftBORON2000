package com.watermelon0117.aicraft.dynamic.client;
import com.google.gson.*;import java.util.*;import java.util.function.Consumer;
import com.mojang.blaze3d.vertex.PoseStack;import com.mojang.blaze3d.vertex.VertexSorting;import com.mojang.blaze3d.pipeline.TextureTarget;import com.mojang.blaze3d.systems.RenderSystem;import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;import net.minecraft.client.Screenshot;import org.joml.Matrix4f;
import com.watermelon0117.aicraft.network.*;
import net.neoforged.api.distmarker.Dist;import net.neoforged.fml.common.EventBusSubscriber;import net.neoforged.bus.api.SubscribeEvent;import net.neoforged.neoforge.client.event.RenderFrameEvent;
/** Automatic isolated production-render callbacks. Never captures the user's screen. */
@EventBusSubscriber(modid="aicraft",value=Dist.CLIENT)
public final class OwnerVisualCapture {
 private static final ArrayDeque<JsonObject> queue=new ArrayDeque<>();private static long lastPacket,lastCapture;
 @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
  if(Minecraft.getInstance().player==null){queue.clear();return;}
  if(!queue.isEmpty()&&System.currentTimeMillis()-lastPacket>=50){PacketHandler.sendToServer(new DynamicWirePacket("owner_frame",queue.remove().toString()));lastPacket=System.currentTimeMillis();}
 }
 public static void install(ClientModuleScope scope,String request,String version,Consumer<PoseStack> renderer){
  final int[] shot={0};final boolean[] failed={false};final JsonObject[] manifest={null};
  scope.listen(RenderFrameEvent.Post.class,event->{
   var mc=Minecraft.getInstance();if(failed[0]||shot[0]>=3||mc.player==null||!scope.isActive())return;
   // Shared across all modules: do not render several expensive scenes in one frame.
   // Backpressure waits BEFORE consuming a stateful renderer sample.
   if(System.nanoTime()-lastCapture<100_000_000L || queue.size()>100)return;
   try{
    if(manifest[0]==null){
     var loaded=scope.captureManifest();
     if(!CaptureEligibility.matches(loaded,mc.player.getStringUUID(),request,version)){
      failed[0]=true;return; // Immutable scope metadata: foreign/mismatched capture never becomes ours.
     }
     manifest[0]=loaded.deepCopy();manifest[0].addProperty("batch",UUID.randomUUID().toString());
    }
    lastCapture=System.nanoTime();
    var target=new TextureTarget(320,256,true,Minecraft.ON_OSX);RenderSystem.backupProjectionMatrix();var view=RenderSystem.getModelViewStack();view.pushMatrix();
    try{
     view.identity();RenderSystem.applyModelViewMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0,320,256,0,-1000,1000),VertexSorting.ORTHOGRAPHIC_Z);
     target.setClearColor(.125f,.157f,.196f,1);target.clear(Minecraft.ON_OSX);target.bindWrite(true);
     var pose=new PoseStack();pose.translate(160,180,0);pose.scale(100,-100,100);pose.mulPose(Axis.XP.rotationDegrees(22));pose.mulPose(Axis.YP.rotationDegrees(new float[]{0,47,90}[shot[0]]));
     PreviewIsolation.run(()->renderer.accept(pose));mc.renderBuffers().bufferSource().endBatch();
     try(var image=Screenshot.takeScreenshot(target)){
      byte[] png=image.asByteArray();if(png.length>400000)throw new IllegalStateException("Box PNG too large");String bytes=Base64.getEncoder().encodeToString(png);int total=(bytes.length()+7999)/8000;
      if(queue.size()+total>210)throw new IllegalStateException("Box upload queue full");
      for(int i=0;i<total;i++){var p=manifest[0].deepCopy();p.addProperty("frame",shot[0]);p.addProperty("part",i);p.addProperty("total",total);p.addProperty("client_pid",ProcessHandle.current().pid());p.addProperty("capture_mode","offscreen_box");p.addProperty("png",bytes.substring(i*8000,Math.min(bytes.length(),(i+1)*8000)));queue.add(p);}
     }
    }finally{
     // Even a failed renderer may have queued vertices in the shared buffer.
     // Drain them into the hidden target, never into the next visible game frame.
     try{target.bindWrite(true);mc.renderBuffers().bufferSource().endBatch();}
     finally{view.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();target.destroyBuffers();mc.getMainRenderTarget().bindWrite(true);}
    }
    shot[0]++;
   }catch(Exception error){failed[0]=true;System.err.println("OWNER_BOX_CAPTURE_FAILED "+error);}
  });
 }
}
