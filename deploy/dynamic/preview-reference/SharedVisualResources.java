package aicraft.dynamic;

import com.mojang.blaze3d.platform.NativeImage;
import com.watermelon0117.aicraft.dynamic.client.ClientModuleScope;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import java.io.InputStream;
import java.util.UUID;

/** Shared client resource ownership; never reference from server entry classes. */
public final class SharedVisualResources {
    private SharedVisualResources() {}
    public static int color255(int value) {
        if(value<0||value>255)throw new IllegalArgumentException("Color channel outside RGB255: "+value);
        return value;
    }
    public static int abgr(int r,int g,int b,int a) {
        return (color255(a)<<24)|(color255(b)<<16)|(color255(g)<<8)|color255(r);
    }
    public static float uv(float value) {
        if(!Float.isFinite(value)||value<0||value>1)throw new IllegalArgumentException("UV outside unit interval: "+value);
        return value;
    }
    public static ResourceLocation texture(ClientModuleScope scope,Class<?> owner,String resource,String version) throws Exception {
        if(!resource.startsWith("/")||resource.contains(".."))throw new IllegalArgumentException("Use absolute JAR resource path");
        NativeImage image;
        try(InputStream in=owner.getResourceAsStream(resource)) {
            if(in==null)throw new IllegalArgumentException("Missing texture in JAR: "+resource);
            image=NativeImage.read(in);
        }
        return texture(scope,image,version);
    }
    /** Takes ownership of the image on success or failure. Must run on client render thread. */
    public static ResourceLocation texture(ClientModuleScope scope,NativeImage image,String version) {
        if(!version.matches("[A-Za-z0-9._-]+")){image.close();throw new IllegalArgumentException("Invalid texture version");}
        if(image.getWidth()<1||image.getHeight()<1||image.getWidth()>4096||image.getHeight()>4096){image.close();throw new IllegalArgumentException("Invalid texture dimensions");}
        ResourceLocation id=ResourceLocation.fromNamespaceAndPath("aicraft","dynamic/"+version.replace('.','_')+"/"+UUID.randomUUID().toString());
        DynamicTexture texture=new DynamicTexture(image);
        try {
            scope.minecraft().getTextureManager().register(id,texture);
            scope.onClose(()->scope.minecraft().getTextureManager().release(id));
            return id;
        } catch(RuntimeException|LinkageError|AssertionError error) { scope.minecraft().getTextureManager().release(id);texture.close();throw error; }
    }
}
