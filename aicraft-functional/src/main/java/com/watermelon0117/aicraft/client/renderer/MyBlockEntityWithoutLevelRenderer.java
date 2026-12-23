package com.watermelon0117.aicraft.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.platform.NativeImage;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.charset.StandardCharsets;
import java.util.*;

@EventBusSubscriber(modid = "aicraft", value = Dist.CLIENT)
public final class MyBlockEntityWithoutLevelRenderer extends BlockEntityWithoutLevelRenderer {
    private static final String FALLBACK_ID = "default";
    private final Map<String, DynamicItemInstance> sprites = new HashMap<>();
    private final IconDecodeQueue icons = new IconDecodeQueue();
    private final Set<String> liveUpdates = new HashSet<>();
    private Object connection;
    private DynamicItemInstance fallback;

    public MyBlockEntityWithoutLevelRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    /* -------------------------------------------------------------------------
     *  Packets → sprites
     * ---------------------------------------------------------------------- */
    public void loadFromPacket(Map<String, byte[]> payload) {
        loadFromPacket(Minecraft.getInstance().getConnection(), payload);
    }

    public void loadFromPacket(Object listener, Map<String, byte[]> payload) {
        if (!accept(listener)) return;
        // Login reads the disk asynchronously. A new icon can arrive ahead of the older snapshot.
        payload.forEach((id, png) -> {
            if (!liveUpdates.contains(id)) icons.submit(id, png);
        });
        prioritizeEquipment();
        icons.start();
    }

    public void addFromPacket(String id, byte[] pngBytes) {
        addFromPacket(Minecraft.getInstance().getConnection(), id, pngBytes);
    }

    public void addFromPacket(Object listener, String id, byte[] pngBytes) {
        if (!accept(listener)) return;
        liveUpdates.add(id);
        icons.submit(id, pngBytes);
        icons.prioritize(id);
        icons.start();
    }

    private boolean accept(Object listener) {
        if (listener == null || listener != Minecraft.getInstance().getConnection()) return false;
        if (connection != listener) {
            reset();
            connection = listener;
        }
        return true;
    }

    private void prioritizeEquipment() {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        for (var item : player.getArmorSlots()) prioritize(item);
        prioritize(player.getOffhandItem());
        prioritize(player.getMainHandItem());
    }

    private void prioritize(ItemStack stack) {
        String id = MainItem.getID(stack);
        if (id == null) return;
        icons.prioritize(id + "__surfaces");
        icons.prioritize(id);
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre event) {
        var renderer = MainItem.renderer;
        if (renderer == null || renderer.connection == null) return;
        if (renderer.connection != Minecraft.getInstance().getConnection()) {
            renderer.reset();
        } else if (!renderer.icons.isEmpty()) {
            renderer.prioritizeEquipment();
            renderer.icons.drain(renderer::install);
        }
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        if (MainItem.renderer != null) MainItem.renderer.reset();
    }

    private void reset() {
        connection = null;
        icons.clear();
        liveUpdates.clear();
        sprites.values().forEach(DynamicItemInstance::close);
        sprites.clear();
    }

    private void install(String id, NativeImage pixels) {
        // A stable resource key lets TextureManager.register close the old texture on replacement.
        var key = ResourceLocation.fromNamespaceAndPath("aicraft",
                "dynamic_map/" + UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)));
        sprites.put(id, new DynamicItemInstance(pixels, key));
    }

    private DynamicItemInstance sprite(String id) {
        var current = sprites.get(id);
        if (current != null) return current;
        if (!icons.isEmpty()) icons.prioritize(id);
        // initializeClient can run on a loader thread. Allocate even the fallback only at first draw.
        if (fallback == null) {
            var white = new NativeImage(16, 16, false);
            white.fillRect(0, 0, 16, 16, -1);
            fallback = new DynamicItemInstance(white, ResourceLocation.fromNamespaceAndPath("aicraft", "dynamic_map/default"));
        }
        return fallback;
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext ctx,
                             PoseStack poseStack, MultiBufferSource buffers,
                             int light, int overlay) {
        if (com.watermelon0117.aicraft.abilities.GeneratedDesign.isBlock(stack)) {
            GeneratedBlockRenderer.draw(stack, poseStack, buffers, light); return;
        }
        String id = Optional.ofNullable(MainItem.getID(stack)).orElse(FALLBACK_ID);
        var visual=com.watermelon0117.aicraft.abilities.CosmeticModel.read(stack);
        poseStack.pushPose();
        if(visual!=null && ctx!=ItemDisplayContext.GUI) {
            boolean first=ctx==ItemDisplayContext.FIRST_PERSON_RIGHT_HAND||ctx==ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
            boolean third=ctx==ItemDisplayContext.THIRD_PERSON_RIGHT_HAND||ctx==ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            boolean left=ctx==ItemDisplayContext.FIRST_PERSON_LEFT_HAND||ctx==ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            poseStack.translate(.5,.5,.5);
            if(visual.volume&&first) {
                poseStack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(left?25:-25));
                poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(left?-90:90));
            }
            double[] rotation=first?visual.first:third?visual.third:new double[3];
            poseStack.translate((left?-1:1)*visual.offset[0],visual.offset[1],visual.offset[2]);
            poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees((float)rotation[0]));
            poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees((float)(rotation[1]*(left?-1:1))));
            poseStack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees((float)(rotation[2]*(left?-1:1))));
            poseStack.scale((float)visual.scale,(float)visual.scale,(float)visual.scale);
            poseStack.translate(-.5,-.5,-.5);
        }
        if(visual!=null&&visual.volume&&ctx!=ItemDisplayContext.GUI) {
            var shape=new com.watermelon0117.aicraft.abilities.GeneratedDesign();shape.parts=visual.parts;
            GeneratedBlockRenderer.drawDesign(stack,poseStack,buffers,light,false,0,shape);
        } else sprite(id).draw(poseStack, buffers, light);
        poseStack.popPose();
    }

    public ResourceLocation getTexture(ItemStack stack){
        String id = Optional.ofNullable(MainItem.getID(stack)).orElse(FALLBACK_ID);
        return sprite(id).rl;
    }
    public ResourceLocation getExtraTexture(String id) {
        DynamicItemInstance sprite = sprites.get(id);
        if (sprite == null) {
            if (!icons.isEmpty()) icons.prioritize(id);
            return null;
        }
        return sprite.rl;
    }

    /* -------------------------------------------------------------------------
     *  Utilities
     * ---------------------------------------------------------------------- */

    private static void vertex(VertexConsumer vc,
                               PoseStack.Pose pose,
                               float x, float y, float z,
                               float u, float v,
                               int uv2,
                               float nx, float ny, float nz) {
        vc.addVertex(pose, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(uv2)
                .setNormal(pose, nx, ny, nz);
    }

    @OnlyIn(Dist.CLIENT)
    public static final class DynamicItemInstance implements AutoCloseable {
        public final DynamicTexture texture;
        public ResourceLocation rl;
        public RenderType renderType;
        public final int size;

        DynamicItemInstance(NativeImage pixels, ResourceLocation key) {
            size = pixels.getWidth();
            rl = key;
            this.renderType = RenderType.entityCutout(rl);
            this.texture = new DynamicTexture(pixels); // Constructor already uploads the image.
            Minecraft.getInstance().getTextureManager().register(rl, texture);
        }

        void draw(PoseStack poseStack, MultiBufferSource source, int uv2) {
            poseStack.pushPose();
            PoseStack.Pose pose = poseStack.last();
            VertexConsumer vc = source.getBuffer(this.renderType);

            float h = 1.0F / size;
            float th2 = Math.max(1.0F / size / 2.0F, 1.0F / 32.0F / 2.0F);  //control thickness to be max(1/size, 1/32) voxel

            // front (+Z)
            vertex(vc, pose, 0, 0, 0.5f + th2, 0, 0, uv2, 0, 0, 1);
            vertex(vc, pose, 1, 0, 0.5f + th2, 1, 0, uv2, 0, 0, 1);
            vertex(vc, pose, 1, 1, 0.5f + th2, 1, 1, uv2, 0, 0, 1);
            vertex(vc, pose, 0, 1, 0.5f + th2, 0, 1, uv2, 0, 0, 1);
            // back (–Z)
            vertex(vc, pose, 0, 1, 0.5f - th2, 0, 1, uv2, 0, 0, -1);
            vertex(vc, pose, 1, 1, 0.5f - th2, 1, 1, uv2, 0, 0, -1);
            vertex(vc, pose, 1, 0, 0.5f - th2, 1, 0, uv2, 0, 0, -1);
            vertex(vc, pose, 0, 0, 0.5f - th2, 0, 0, uv2, 0, 0, -1);
            for (int i = 0; i < size; i++) {
                float y = (float) i / size;                 // bottom face  (-Y)
                vertex(vc, pose, 0, y, 0.5f - th2, 0, y, uv2, 0, -1, 0);
                vertex(vc, pose, 1, y, 0.5f - th2, 1, y, uv2, 0, -1, 0);
                vertex(vc, pose, 1, y, 0.5f + th2, 1, y + h, uv2, 0, -1, 0);
                vertex(vc, pose, 0, y, 0.5f + th2, 0, y + h, uv2, 0, -1, 0);
            }
            for (int i = 0; i < size; i++) {
                float y = (float) (i + 1) / size;           // top face (+Y)
                vertex(vc, pose, 0, y, 0.5f + th2, 0, y, uv2, 0, 1, 0);
                vertex(vc, pose, 1, y, 0.5f + th2, 1, y, uv2, 0, 1, 0);
                vertex(vc, pose, 1, y, 0.5f - th2, 1, y - h, uv2, 0, 1, 0);
                vertex(vc, pose, 0, y, 0.5f - th2, 0, y - h, uv2, 0, 1, 0);
            }
            for (int i = 0; i < size; i++) {
                float x = (float) i / size;                 // west face (-X)
                vertex(vc, pose, x, 0, 0.5f + th2, x, 0, uv2, -1, 0, 0);
                vertex(vc, pose, x, 1, 0.5f + th2, x, 1, uv2, -1, 0, 0);
                vertex(vc, pose, x, 1, 0.5f - th2, x + h, 1, uv2, -1, 0, 0);
                vertex(vc, pose, x, 0, 0.5f - th2, x + h, 0, uv2, -1, 0, 0);
            }
            for (int i = 0; i < size; i++) {
                float x = (float) (i + 1) / size;           // east face (+X)
                vertex(vc, pose, x, 0, 0.5f - th2, x, 0, uv2, 1, 0, 0);
                vertex(vc, pose, x, 1, 0.5f - th2, x, 1, uv2, 1, 0, 0);
                vertex(vc, pose, x, 1, 0.5f + th2, x - h, 1, uv2, 1, 0, 0);
                vertex(vc, pose, x, 0, 0.5f + th2, x - h, 0, uv2, 1, 0, 0);
            }
            poseStack.popPose();
        }

        @Override
        public void close() {
            Minecraft.getInstance().getTextureManager().release(rl);
        }
    }
}
