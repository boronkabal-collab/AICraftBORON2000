package aicraft.dynamic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import java.util.*;
import aicraft.dynamic.SharedModelData.*;

/** Bedrock model units (1/16 block), native box UVs and hierarchical animation. */
public final class SharedModelRenderer {
    private final ModelPart root;
    private final Map<String,ModelPart> bones=new LinkedHashMap<>();
    private final Geometry geometry;
    public SharedModelRenderer(Geometry input,int width,int height) {
        if(width<1||height<1||width>4096||height>4096)throw new IllegalArgumentException("Invalid UV size");
        if(input==null)throw new IllegalArgumentException("Missing geometry");
        geometry=input.hasShapes()?Shapes.expand(input,List.of()).geometry():input;
        if(geometry.bones().size()>64||geometry.cubeCount()>2048)throw new IllegalArgumentException("Model exceeds geometry budget");
        Map<String,Geometry.Bone> index=new LinkedHashMap<>();
        for(var b:geometry.bones()) {
            if(b.name()==null||b.name().isBlank()||index.put(b.name(),b)!=null)throw new IllegalArgumentException("Invalid/duplicate bone");
            vector(b.pivot(),3);vector(b.rotation(),3);
            for(var c:b.cubes()){vector(c.origin(),3);vector(c.size(),3);vector(c.rotation(),3);vector(c.pivot(),3);vector(c.uv(),2);if(c.inflate()!=null&&!Double.isFinite(c.inflate()))throw new IllegalArgumentException("Nonfinite inflate");for(int i=0;i<3;i++)if(get(c.size(),i)<0)throw new IllegalArgumentException("Negative cube size");}
        }
        for(var b:geometry.bones()) {
            Set<String> seen=new HashSet<>();var cursor=b;
            while(cursor!=null){if(!seen.add(cursor.name()))throw new IllegalArgumentException("Bone cycle");String parent=cursor.parent();if(parent!=null&&!parent.isBlank()&&!index.containsKey(parent))throw new IllegalArgumentException("Unknown parent "+parent);cursor=index.get(parent);}
        }
        MeshDefinition mesh=new MeshDefinition();Set<String> added=new HashSet<>();
        for(var b:geometry.bones())if(b.parent()==null||b.parent().isBlank())add(mesh.getRoot(),b,0,0,0,added);
        root=LayerDefinition.create(mesh,width,height).bakeRoot();
        collect(root,geometry.bones().stream().filter(b->b.parent()==null||b.parent().isBlank()).toList());
    }
    private void add(PartDefinition parent,Geometry.Bone b,double px,double py,double pz,Set<String> added) {
        if(!added.add(b.name()))throw new IllegalArgumentException("Repeated bone");
        double x=get(b.pivot(),0),y=get(b.pivot(),1),z=get(b.pivot(),2);
        PartDefinition part=parent.addOrReplaceChild(b.name(),CubeListBuilder.create(),pose(x-px,y-py,z-pz,b.rotation()));
        int i=0;
        for(var c:b.cubes()) {
            double ox=get(c.origin(),0),oy=get(c.origin(),1),oz=get(c.origin(),2),sx=get(c.size(),0),sy=get(c.size(),1),sz=get(c.size(),2);
            double cx=x,cy=y,cz=z;
            if(c.rotated()){cx=c.pivot()==null?ox+sx/2:get(c.pivot(),0);cy=c.pivot()==null?oy+sy/2:get(c.pivot(),1);cz=c.pivot()==null?oz+sz/2:get(c.pivot(),2);}
            CubeListBuilder cube=CubeListBuilder.create().texOffs((int)get(c.uv(),0),(int)get(c.uv(),1)).mirror(Boolean.TRUE.equals(c.mirror())).addBox((float)(cx-ox-sx),(float)(cy-oy-sy),(float)(oz-cz),(float)sx,(float)sy,(float)sz,new CubeDeformation(c.inflate()==null?0:c.inflate().floatValue()));
            part.addOrReplaceChild("__cube_"+i++,cube,c.rotated()?pose(cx-x,cy-y,cz-z,c.rotation()):PartPose.ZERO);
        }
        for(var child:geometry.bones())if(b.name().equals(child.parent()))add(part,child,x,y,z,added);
    }
    private void collect(ModelPart parent,List<Geometry.Bone> list) {
        for(var b:list){ModelPart part=parent.getChild(b.name());bones.put(b.name(),part);part.visible=!Boolean.FALSE.equals(b.visible());part.setInitialPose(part.storePose());collect(part,geometry.bones().stream().filter(c->b.name().equals(c.parent())).toList());}
    }
    public void animate(Animation animation,double seconds) {
        for(ModelPart part:bones.values())part.resetPose();
        Pose sampled=AnimationSampler.sample(animation,seconds);
        for(var entry:bones.entrySet()) {double[] p=sampled.of(entry.getKey());ModelPart part=entry.getValue();part.x-=(float)p[0];part.y-=(float)p[1];part.z+=(float)p[2];part.xRot-=(float)Math.toRadians(p[3]);part.yRot-=(float)Math.toRadians(p[4]);part.zRot+=(float)Math.toRadians(p[5]);part.xScale=(float)p[6];part.yScale=(float)p[7];part.zScale=(float)p[8];}
    }
    public void render(PoseStack stack,VertexConsumer vertices,int light,int overlay,int argb) {
        stack.pushPose();try{stack.scale(-1,-1,1);root.render(stack,vertices,light,overlay,argb);}finally{stack.popPose();}
    }
    private static PartPose pose(double x,double y,double z,List<Double> r){return PartPose.offsetAndRotation((float)-x,(float)-y,(float)z,(float)Math.toRadians(-get(r,0)),(float)Math.toRadians(-get(r,1)),(float)Math.toRadians(get(r,2)));}
    private static double get(List<Double> v,int i){return v==null||i>=v.size()?0:v.get(i);}
    private static void vector(List<Double> v,int n){if(v==null)return;if(v.size()!=n)throw new IllegalArgumentException("Invalid vector length");for(Double x:v)if(x==null||!Double.isFinite(x))throw new IllegalArgumentException("Nonfinite model coordinate");}
}
