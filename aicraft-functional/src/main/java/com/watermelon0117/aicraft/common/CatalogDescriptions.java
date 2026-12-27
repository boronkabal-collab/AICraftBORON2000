package com.watermelon0117.aicraft.common;

import com.watermelon0117.aicraft.abilities.GeneratedDesign;
import com.watermelon0117.aicraft.dynamic.DynamicModules;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import java.util.HashMap;
import java.util.Map;

/** Snapshot public item descriptions without executing mechanic events or mutating saved items. */
public final class CatalogDescriptions {
    private CatalogDescriptions() {}
    public static Map<String,ItemStack> snapshot(Map<String,ItemStack> catalog) {
        var result = new HashMap<String,ItemStack>(catalog.size());
        catalog.forEach((id,canonical) -> {
            var stack = canonical.copy();
            try {
                if (!stack.isEmpty() && MainItem.isMainItem(stack)) {
                    var mechanic = DynamicModules.find(stack); // published only, not virtual test mechanics
                    if (mechanic != null) {
                        String description = GeneratedDesign.shortDescription(mechanic.description());
                        if (!description.isBlank() && description.codePointCount(0,description.length()) <= 1024
                                && !description.equals(MainItem.getAICraftData(stack).getString("nativeDescription"))) {
                            var tag=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
                            var data=tag.getCompound("aicraft");data.putString("nativeDescription",description);tag.put("aicraft",data);
                            stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
                        }
                    }
                }
            } catch (RuntimeException | LinkageError | AssertionError ignored) {
                // A faulty description must not block login or create an unbounded log loop.
            }
            result.put(id,stack);
        });
        return result;
    }
}
