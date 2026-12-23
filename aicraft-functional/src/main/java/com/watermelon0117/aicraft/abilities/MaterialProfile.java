package com.watermelon0117.aicraft.abilities;

import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import java.util.*;

/** Derived from actual stacks, including abilities of previously generated ingredients. */
public final class MaterialProfile {
    public final Set<String> capabilities = new LinkedHashSet<>();
    public final Set<String> roles = new LinkedHashSet<>();
    public final List<GeneratedDesign> inheritedDesigns = new ArrayList<>();
    public final List<AbilityProgram.Step> inherited = new ArrayList<>();
    public int durability = 0;
    public int tier = -1;
    public double attackDamage = 0;
    public double attackSpeed = -4;
    public boolean door;
    public boolean electrical;
    public int foodNutrition, foodServings;
    public float foodSaturation;
    public final ItemEnchantments.Mutable enchantments = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
    public final Map<String, AbilityProgram.Step> potionDefaults = new LinkedHashMap<>();
    public static MaterialProfile of(ItemStackArray recipe) {
        MaterialProfile p = new MaterialProfile();
        for (ItemStack stack : recipe.items) {
            if (stack.isEmpty()) continue;
            var design = GeneratedDesign.read(stack); if (design != null) p.inheritedDesigns.add(design);
            Item item = stack.getItem();
            String key = BuiltInRegistries.ITEM.getKey(item).getPath();
            if (item instanceof BlockItem block && block.getBlock() instanceof net.minecraft.world.level.block.DoorBlock) p.door = true;
            if (item == Items.REDSTONE || item == Items.REDSTONE_BLOCK || item == Items.REPEATER || item == Items.COMPARATOR || item == Items.LEVER || item == Items.TARGET) p.electrical = true;
            var food = design != null && design.kind.equals("block") ? null : item.getFoodProperties(stack, null);
            if (food != null) {
                p.foodNutrition = Math.max(p.foodNutrition, food.nutrition());
                p.foodSaturation = Math.max(p.foodSaturation, food.saturation());
                p.foodServings = Math.min(64, p.foodServings + stack.getCount());
            }
            if (design != null) {
                p.door |= design.rules.stream().anyMatch(r -> r.operation.equals("door"));
                p.electrical |= design.rules.stream().anyMatch(r -> r.operation.equals("signal"));
                p.foodNutrition = Math.max(p.foodNutrition, design.foodNutrition);
                p.foodSaturation = Math.max(p.foodSaturation, design.foodSaturation);
                p.foodServings = Math.min(64, p.foodServings + Math.max(0, design.foodServings - MainItem.getAICraftData(stack).getInt("servingsUsed")) * stack.getCount());
            }
            p.durability = Math.max(p.durability, stack.getMaxDamage());
            for (var entry : stack.getAttributeModifiers().modifiers()) {
                if (entry.attribute().equals(Attributes.ATTACK_DAMAGE)) p.attackDamage = Math.max(p.attackDamage, entry.modifier().amount());
                if (entry.attribute().equals(Attributes.ATTACK_SPEED)) p.attackSpeed = Math.max(p.attackSpeed, entry.modifier().amount());
            }
            for (var entry : stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet())
                p.enchantments.upgrade(entry.getKey(), entry.getIntValue());
            if (item instanceof PickaxeItem) p.roles.add("isPickaxe");
            if (item instanceof AxeItem) p.roles.add("isAxe");
            if (item instanceof ShovelItem) p.roles.add("isShovel");
            if (item instanceof HoeItem) p.roles.add("isHoe");
            if (item instanceof ShieldItem || MainItem.isShield(stack)) p.roles.add("isShield");
            if (item instanceof SwordItem) p.roles.add("isMelee");
            if (item instanceof TieredItem tool && tool.getTier() instanceof Tiers t) p.tier = strongerTier(p.tier, t.ordinal());
            if (item instanceof BowItem) p.capabilities.add("bow");
            if (item == Items.ENDER_PEARL || item == Items.ENDER_EYE || item == Items.CHORUS_FRUIT) p.capabilities.add("teleport");
            if (item == Items.BLAZE_ROD || item == Items.BLAZE_POWDER || item == Items.FIRE_CHARGE || item == Items.FLINT_AND_STEEL || item == Items.LAVA_BUCKET) p.capabilities.add("ignite");
            if (item == Items.TNT || item == Items.GUNPOWDER || item == Items.FIREWORK_ROCKET) p.capabilities.add("explode");
            if (item == Items.SLIME_BALL || item == Items.SLIME_BLOCK || item == Items.WIND_CHARGE || item == Items.BREEZE_ROD) p.capabilities.add("knockback");
            if (item == Items.GOLDEN_APPLE || item == Items.ENCHANTED_GOLDEN_APPLE || item == Items.GHAST_TEAR) p.capabilities.add("heal");
            if (item == Items.LIGHTNING_ROD || item == Items.TRIDENT) p.capabilities.add("lightning");
            var potion = stack.get(DataComponents.POTION_CONTENTS);
            if (potion != null) for (var effect : potion.getAllEffects()) {
                p.capabilities.add("effect");
                p.capabilities.add("effect:" + BuiltInRegistries.MOB_EFFECT.getKey(effect.getEffect().value()));
                String effectKey = BuiltInRegistries.MOB_EFFECT.getKey(effect.getEffect().value()).toString();
                AbilityProgram.Step template = new AbilityProgram.Step("use", "effect", "owner");
                template.effect = effectKey; template.duration = effect.getDuration(); template.power = effect.getAmplifier() + 1;
                p.potionDefaults.merge(effectKey, template, (a,b) -> { a.duration = Math.max(a.duration, b.duration); a.power = Math.max(a.power, b.power); return a; });
            }
            if (key.equals("ice") || key.equals("packed_ice") || key.equals("blue_ice") || key.equals("snowball")) {
                p.capabilities.add("effect"); p.capabilities.add("effect:minecraft:slowness");
            }
            if (MainItem.isMainItem(stack)) {
                CompoundTag data = MainItem.getAICraftData(stack);
                for (String role : List.of("isPickaxe", "isAxe", "isShovel", "isHoe", "isMelee", "isShield")) if (data.getBoolean(role)) p.roles.add(role);
                if (data.getBoolean("isBow")) p.capabilities.add("bow");
                for (AbilityProgram.Step step : AbilityProgram.read(data.getString("abilityProgram"))) {
                    if (step.action != null) p.capabilities.add(step.action);
                    if (step.effect != null) p.capabilities.add("effect:" + step.effect);
                    if (p.inherited.size() < 8) p.inherited.add(step);
                }
                if (!p.roles.isEmpty()) p.tier = strongerTier(p.tier, data.getByte("tier"));
            }
        }
        return p;
    }
    public String describe() {
        var currentMechanics = new com.google.gson.JsonArray();
        for (var design : inheritedDesigns) {
            var facts = AbilityProgram.JSON.toJsonTree(design).getAsJsonObject();
            facts.remove("summary");
            for (var rule : facts.getAsJsonArray("rules")) rule.getAsJsonObject().remove("summary");
            currentMechanics.add(facts);
        }
        return "Inherited tool roles: " + roles + "; thematic affordances (not proof of executable abilities): " + capabilities
                + "; door interaction: " + door + "; food portions: " + foodServings + "; nutrition per portion: " + foodNutrition
                + "; inherited programs: " + AbilityProgram.JSON.toJson(inherited) + "; base durability: " + durability
                + "; current ingredient mechanics (without crafting history): " + currentMechanics + "; potion strengths: " + AbilityProgram.JSON.toJson(potionDefaults.values());
    }
    private static int strongerTier(int first, int second) {
        int[] ranks = {0, 1, 2, 3, 0, 4}; // Gold is fast but cannot replace diamond harvesting capability.
        if (second < 0 || second >= ranks.length) return first;
        return first < 0 || ranks[second] > ranks[first] ? second : first;
    }
    public void apply(ItemStack result, List<AbilityProgram.Step> proposed) {
        List<AbilityProgram.Step> program = new ArrayList<>();
        if (proposed != null) for (AbilityProgram.Step step : proposed) {
            if (program.size() >= 4) break;
            try { program.addAll(AbilityProgram.validate(List.of(step), capabilities)); }
            catch (RuntimeException ignored) {}
        }
        boolean modelWrote = proposed != null && !proposed.isEmpty();
        int limit = modelWrote ? 4 : 8;
        boolean canMine = !roles.isEmpty() || MainItem.getAICraftData(result).getBoolean("isPickaxe")
                || MainItem.getAICraftData(result).getBoolean("isAxe") || MainItem.getAICraftData(result).getBoolean("isShovel")
                || MainItem.getAICraftData(result).getBoolean("isHoe");
        program.removeIf(step -> step.trigger.equals("consume") && !result.is(com.watermelon0117.aicraft.init.ItemInit.MAIN_FOOD_ITEM.get()));
        program.removeIf(step -> step.trigger.equals("mine") && !canMine);
        for (AbilityProgram.Step inheritedStep : inherited) {
            if (program.size() < limit && program.stream().noneMatch(s -> s.action.equals(inheritedStep.action) && Objects.equals(s.effect, inheritedStep.effect))) program.add(inheritedStep);
        }
        // A missing model field must never turn a functional ingredient into a decoration.
        String defaultTrigger = capabilities.contains("bow") ? "projectile_hit" : roles.contains("isMelee") ? "melee_hit" : "use";
        for (String capability : capabilities) {
            if (capability.equals("bow") || capability.equals("effect") || program.size() >= limit) continue;
            String action = capability.startsWith("effect:") ? "effect" : capability;
            String effect = capability.startsWith("effect:") ? capability.substring(7) : null;
            if (program.stream().anyMatch(s -> s.action.equals(action) && Objects.equals(s.effect, effect))) continue;
            AbilityProgram.Step step = new AbilityProgram.Step(defaultTrigger, action,
                    action.equals("teleport") || action.equals("heal") ? "owner" : defaultTrigger.equals("use") ? "nearby" : "target");
            step.effect = effect;
            if (effect != null && potionDefaults.containsKey(effect)) {
                var original = potionDefaults.get(effect); step.duration = Math.min(1200, original.duration); step.power = Math.min(3, original.power);
            }
            if (step.target.equals("nearby")) step.radius = 3;
            if (action.equals("teleport")) step.cooldown = 40;
            if (action.equals("explode")) { step.power = 1; step.cooldown = 60; }
            program.add(step);
        }
        CompoundTag data = MainItem.getAICraftData(result);
        for (String role : roles) data.putBoolean(role, true);
        if (tier >= 0) data.putByte("tier", (byte) tier);
        if (attackDamage > 0) {
            double bonus = Tiers.values()[Math.max(0, Math.min(5, data.getByte("tier")))].getAttackDamageBonus();
            data.putDouble("attackDamage", Math.max(data.getDouble("attackDamage"), attackDamage - bonus));
            data.putDouble("attackSpeed", Math.max(data.contains("attackSpeed") ? data.getDouble("attackSpeed") : -4, attackSpeed));
        }
        data.putBoolean("isBow", capabilities.contains("bow"));
        data.putString("abilityProgram", AbilityProgram.JSON.toJson(program));
        data.putInt("abilityVersion", 1);
        int maxDamage = Math.max(durability, Math.max(result.getMaxDamage(), program.isEmpty() ? 0 : 250));
        data.putInt("functionalDurability", maxDamage);
        CompoundTag root = result.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        root.put("aicraft", data); result.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(root));
        if (maxDamage > 0) {
            result.set(DataComponents.MAX_STACK_SIZE, 1); result.set(DataComponents.MAX_DAMAGE, maxDamage); result.set(DataComponents.DAMAGE, 0);
        }
        if (recipeFireResistance()) result.set(DataComponents.FIRE_RESISTANT, net.minecraft.util.Unit.INSTANCE);
        if (!enchantments.toImmutable().isEmpty()) result.set(DataComponents.ENCHANTMENTS, enchantments.toImmutable());
    }
    private boolean recipeFireResistance() { return tier == Tiers.NETHERITE.ordinal(); }
}
