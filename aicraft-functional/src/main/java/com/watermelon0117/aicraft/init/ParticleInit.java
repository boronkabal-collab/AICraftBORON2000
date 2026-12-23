package com.watermelon0117.aicraft.init;

import com.mojang.serialization.MapCodec;
import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.particle.DynFoodParticleOption;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ParticleInit {
    public static final DeferredRegister<ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(BuiltInRegistries.PARTICLE_TYPE, AICraftingTable.MODID);

    public static final DeferredHolder<ParticleType<?>, ParticleType<DynFoodParticleOption>> DYN_FOOD =
            PARTICLE_TYPES.register("dyn_food", () ->
                    new ParticleType<>(false) {
                        @Override
                        public MapCodec<DynFoodParticleOption> codec() {
                            return DynFoodParticleOption.codec(this);
                        }

                        @Override
                        public StreamCodec<? super RegistryFriendlyByteBuf, DynFoodParticleOption> streamCodec() {
                            return DynFoodParticleOption.streamCodec(this);
                        }
                    });
}
