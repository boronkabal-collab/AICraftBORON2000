package com.watermelon0117.aicraft.nativecode;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;

public record NativeContext(String event,ServerLevel level,Player player,LivingEntity target,ItemStack stack,Vec3 position,com.watermelon0117.aicraft.generated.GeneratedBlockEntity block) {
    public CompoundTag state() { return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("nativeState"); }
    public void saveState(CompoundTag state) {
        var root=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.put("nativeState",state);stack.set(DataComponents.CUSTOM_DATA,CustomData.of(root));
    }
}
