package com.watermelon0117.aicraft.client;

import com.watermelon0117.aicraft.items.MainItem;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderTooltipEvent;

/** Let the standard tooltip renderer wrap complete styled text inside the GUI. */
@EventBusSubscriber(modid="aicraft", value=Dist.CLIENT)
public final class GeneratedItemTooltips {
    @SubscribeEvent public static void gather(RenderTooltipEvent.GatherComponents event) {
        if (!(event.getItemStack().getItem() instanceof MainItem)) return;
        int width=Math.max(1, Math.min(260, event.getScreenWidth()-24));
        if(event.getMaxWidth()>0) width=Math.min(width,event.getMaxWidth());
        event.setMaxWidth(width);
    }
}
