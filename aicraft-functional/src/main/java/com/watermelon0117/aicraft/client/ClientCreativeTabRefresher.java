package com.watermelon0117.aicraft.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.neoforge.client.CreativeModeTabSearchRegistry;
import java.util.List;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public final class ClientCreativeTabRefresher {
    private ClientCreativeTabRefresher() {
    }

    public static void refresh() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }

        boolean hasPermissions = minecraft.player.getPermissionLevel() >= 2;
        var parameters = new CreativeModeTab.ItemDisplayParameters(minecraft.level.enabledFeatures(),
                hasPermissions,minecraft.level.registryAccess());
        if (!CreativeModeTabs.tryRebuildTabContents(parameters.enabledFeatures(),parameters.hasPermissions(),parameters.holders())) {
            // Vanilla cache watches feature flags and registry identity, not our synchronized catalog.
            CreativeModeTabs.allTabs().stream().filter(tab->tab.getType()==CreativeModeTab.Type.CATEGORY).forEach(tab->tab.buildContents(parameters));
            CreativeModeTabs.allTabs().stream().filter(tab->tab.getType()!=CreativeModeTab.Type.CATEGORY).forEach(tab->tab.buildContents(parameters));
        }
        var listener = minecraft.getConnection();
        if (listener != null) for (var tab : CreativeModeTabs.allTabs()) if (tab.hasSearchBar()) {
            var items = List.copyOf(tab.getDisplayItems());
            listener.searchTrees().updateCreativeTooltips(parameters.holders(),items,CreativeModeTabSearchRegistry.getNameSearchKey(tab));
            listener.searchTrees().updateCreativeTags(items,CreativeModeTabSearchRegistry.getTagSearchKey(tab));
        }

        if (minecraft.screen instanceof CreativeModeInventoryScreen) {
            minecraft.setScreen(new CreativeModeInventoryScreen(
                    minecraft.player,
                    minecraft.level.enabledFeatures(),
                    hasPermissions));
        }
    }
}
