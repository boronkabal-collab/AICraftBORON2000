package com.watermelon0117.aicraft.event;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.client.screen.AICraftingTableScreen;
import com.watermelon0117.aicraft.client.screen.MyCraftingScreen;
import com.watermelon0117.aicraft.init.*;
import com.watermelon0117.aicraft.particle.DynFoodParticle;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

@EventBusSubscriber(modid = AICraftingTable.MODID, value = Dist.CLIENT)
public class ModClientEvents {
    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event){
event.registerBlockEntityRenderer(BlockEntityInit.GENERATED_BE.get(), com.watermelon0117.aicraft.client.renderer.GeneratedBlockRenderer::new);
    }

    @SubscribeEvent
    public static void registerMenuScreens(RegisterMenuScreensEvent event) {
        event.register(MenuInit.MAIN_MENU.get(), AICraftingTableScreen::new);
        event.register(MenuInit.MY_CRAFTING_MENU.get(), MyCraftingScreen::new);
    }

    @SubscribeEvent
    public static void registerParticleProvidersEvent(RegisterParticleProvidersEvent event) {
        event.registerSpecial(ParticleInit.DYN_FOOD.get(), new DynFoodParticle.Provider());
    }
}
