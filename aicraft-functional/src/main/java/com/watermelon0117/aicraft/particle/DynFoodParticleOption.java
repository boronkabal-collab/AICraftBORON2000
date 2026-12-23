package com.watermelon0117.aicraft.particle;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

public final class DynFoodParticleOption implements ParticleOptions {
    private static final Codec<ItemStack> ITEM_CODEC = Codec.withAlternative(
            ItemStack.SINGLE_ITEM_CODEC,
            ItemStack.ITEM_NON_AIR_CODEC,
            ItemStack::new);

    private final ParticleType<DynFoodParticleOption> type;
    private final ItemStack itemStack;

    public static MapCodec<DynFoodParticleOption> codec(ParticleType<DynFoodParticleOption> type) {
        return ITEM_CODEC
                .xmap(stack -> new DynFoodParticleOption(type, stack), option -> option.itemStack)
                .fieldOf("item");
    }

    public static StreamCodec<? super RegistryFriendlyByteBuf, DynFoodParticleOption> streamCodec(
            ParticleType<DynFoodParticleOption> type) {
        return ItemStack.STREAM_CODEC.map(
                stack -> new DynFoodParticleOption(type, stack),
                option -> option.itemStack);
    }

    public DynFoodParticleOption(ParticleType<DynFoodParticleOption> type, ItemStack itemStack) {
        if (itemStack.isEmpty()) {
            throw new IllegalArgumentException("Empty stacks are not allowed");
        }
        this.type = type;
        this.itemStack = itemStack.copy();
    }

    @Override
    public ParticleType<DynFoodParticleOption> getType() {
        return this.type;
    }

    public ItemStack getItem() {
        return this.itemStack;
    }
}
