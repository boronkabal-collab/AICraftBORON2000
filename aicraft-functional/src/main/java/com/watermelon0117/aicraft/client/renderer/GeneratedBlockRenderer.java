package com.watermelon0117.aicraft.client.renderer;
import com.mojang.blaze3d.vertex.*;
import com.watermelon0117.aicraft.abilities.GeneratedDesign;
import com.watermelon0117.aicraft.generated.*;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
/** Material surfaces with a single optional front illustration. */
public class GeneratedBlockRenderer implements BlockEntityRenderer<GeneratedBlockEntity> {
    public GeneratedBlockRenderer(BlockEntityRendererProvider.Context c){}
    @Override public void render(GeneratedBlockEntity be,float partial,PoseStack poses,MultiBufferSource buffers,int light,int overlay){draw(be.blueprint,poses,buffers,light,be.memory.getBoolean("open"),be.memory.getInt("facing"));}
    public static void draw(ItemStack stack,PoseStack poses,MultiBufferSource buffers,int light){draw(stack,poses,buffers,light,false,0);}
    public static ResourceLocation surface(String material){return ResourceLocation.withDefaultNamespace("textures/block/"+switch(material){case "stone"->"stone";case "metal"->"iron_block";case "glass"->"glass";case "obsidian"->"obsidian";default->"oak_planks";}+".png");}
    public static void draw(ItemStack stack,PoseStack poses,MultiBufferSource buffers,int light,boolean open,int facing){var design=GeneratedDesign.read(stack);if(design==null||MainItem.renderer==null)return;
        drawDesign(stack,poses,buffers,light,open,facing,design);
    }
    public static void drawDesign(ItemStack stack,PoseStack poses,MultiBufferSource buffers,int light,boolean open,int facing,GeneratedDesign design) {
        var pose=poses.last();ResourceLocation pictureTexture=null;
        ResourceLocation atlas=design.surfaceAtlas?MainItem.renderer.getExtraTexture(MainItem.getID(stack)+"__surfaces"):null;
        for(var part:design.parts){double[] bounds=GeneratedBlock.partBounds(part,open,facing);
            float x=(float)bounds[0],y=(float)bounds[1],z=(float)bounds[2],X=(float)bounds[3],Y=(float)bounds[4],Z=(float)bounds[5];
            boolean picture="picture".equals(part.material)||"food".equals(part.material);
            if(picture&&pictureTexture==null)pictureTexture=MainItem.renderer.getTexture(stack);
            int side=Math.floorMod(facing-(open&&part.moving?1:0),4);
            var body=surface(part.material);
            // A new RenderType ends the previous builder, so each face must take its buffer immediately before writing.
            face(buffers,pose,light,picture&&side==0?pictureTexture:body,0,0,-1,new float[][]{{X,y,z},{x,y,z},{x,Y,z},{X,Y,z}},picture&&side==0?1:X-x,picture&&side==0?1:Y-y,atlas,picture&&side==0?"picture":picture?"wood":part.material);
            face(buffers,pose,light,picture&&side==2?pictureTexture:body,0,0,1,new float[][]{{x,y,Z},{X,y,Z},{X,Y,Z},{x,Y,Z}},picture&&side==2?1:X-x,picture&&side==2?1:Y-y,atlas,picture&&side==2?"picture":picture?"wood":part.material);
            face(buffers,pose,light,picture&&side==3?pictureTexture:body,-1,0,0,new float[][]{{x,y,z},{x,y,Z},{x,Y,Z},{x,Y,z}},picture&&side==3?1:Z-z,picture&&side==3?1:Y-y,atlas,picture&&side==3?"picture":picture?"wood":part.material);
            face(buffers,pose,light,picture&&side==1?pictureTexture:body,1,0,0,new float[][]{{X,y,Z},{X,y,z},{X,Y,z},{X,Y,Z}},picture&&side==1?1:Z-z,picture&&side==1?1:Y-y,atlas,picture&&side==1?"picture":picture?"wood":part.material);
            face(buffers,pose,light,body,0,1,0,new float[][]{{x,Y,Z},{X,Y,Z},{X,Y,z},{x,Y,z}},X-x,Z-z,atlas,picture?"wood":part.material);
            face(buffers,pose,light,body,0,-1,0,new float[][]{{x,y,z},{X,y,z},{X,y,Z},{x,y,Z}},X-x,Z-z,atlas,picture?"wood":part.material);
        }
    }
    private static void face(MultiBufferSource buffers,PoseStack.Pose pose,int light,ResourceLocation texture,float nx,float ny,float nz,float[][] corners,float width,float height,ResourceLocation atlas,String material){
        if(width==0||height==0)return;
        if(atlas!=null){var bounds=com.watermelon0117.aicraft.common.SurfaceAtlas.bounds(material,width,height);quad(buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)),pose,light,nx,ny,nz,corners,bounds[0],bounds[1],bounds[2],bounds[3]);}
        else if(texture!=null)quad(buffers.getBuffer(RenderType.entityCutoutNoCull(texture)),pose,light,nx,ny,nz,corners,0,0,width,height);
    }
    private static void quad(VertexConsumer v,PoseStack.Pose p,int light,float nx,float ny,float nz,float[][] c,float u0,float v0,float u1,float v1){float[][] uv={{u0,v1},{u1,v1},{u1,v0},{u0,v0}};int shade=ny>0?255:ny<0?128:nx!=0?185:220;for(int i=0;i<4;i++)v.addVertex(p,c[i][0],c[i][1],c[i][2]).setColor(shade,shade,shade,255).setUv(uv[i][0],uv[i][1]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(p,nx,ny,nz);}
}
