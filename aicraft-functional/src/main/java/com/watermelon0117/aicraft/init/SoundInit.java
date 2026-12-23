package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import java.util.function.Supplier;

public final class SoundInit {
    public static final DeferredRegister<SoundEvent> SOUNDS =
        DeferredRegister.create(BuiltInRegistries.SOUND_EVENT, AICraftingTable.MODID);
    public static final Supplier<SoundEvent> RIVET_FIRE = register("rivet_fire");
    public static final Supplier<SoundEvent> RIVET_HIT = register("rivet_hit");
    public static final Supplier<SoundEvent> RIVET_READY = register("rivet_ready");
    private static Supplier<SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, name)));
    }
}
