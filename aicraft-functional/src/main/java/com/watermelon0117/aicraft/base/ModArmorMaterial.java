package com.watermelon0117.aicraft.base;

import com.watermelon0117.aicraft.AICraftingTable;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public record ModArmorMaterial(String name, int durabilityMultiplier, int[] protection, int enchantability, SoundEvent equipSound,
                               float toughness, float knockbackResistance, Supplier<Ingredient> repairMaterial) {
    public int getDurabilityForType(ArmorItem.Type type) {
        return type.getDurability(durabilityMultiplier);
    }

    public int getDefenseForType(ArmorItem.Type type) {
        int index = type.getSlot().getIndex();
        return index >= 0 && index < this.protection.length ? this.protection[index] : 0;
    }

    public int getEnchantmentValue() {
        return this.enchantability;
    }

    public SoundEvent getEquipSound() {
        return this.equipSound;
    }

    public Ingredient getRepairIngredient() {
        return this.repairMaterial.get();
    }

    public String getName() {
        return AICraftingTable.MODID + ":" + this.name;
    }

    public float getToughness() {
        return this.toughness;
    }

    public float getKnockbackResistance() {
        return this.knockbackResistance;
    }

    public ArmorMaterial createMaterial() {
        Map<ArmorItem.Type, Integer> defense = new EnumMap<>(ArmorItem.Type.class);
        for (ArmorItem.Type type : ArmorItem.Type.values()) {
            defense.put(type, getDefenseForType(type));
        }
        ArmorMaterial.Layer layer = new ArmorMaterial.Layer(
                ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, this.name));
        return new ArmorMaterial(
                defense,
                this.enchantability,
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(this.equipSound),
                this.repairMaterial,
                List.of(layer),
                this.toughness,
                this.knockbackResistance);
    }
}
