package com.watermelon0117.aicraft.abilities;

import com.google.gson.Gson;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** A small executable language. The model writes programs, not names of preset weapons. */
public final class AbilityProgram {
    public static final Gson JSON = new Gson();
    public static final Set<String> TRIGGERS = Set.of("use", "melee_hit", "projectile_hit", "consume", "mine");
    public static final Set<String> ACTIONS = Set.of("teleport", "ignite", "heal", "knockback", "effect", "explode", "pull", "lightning");
    public static final Set<String> TARGETS = Set.of("owner", "target", "nearby");
    public static final Set<String> CONDITIONS = Set.of("always", "sneaking", "burning", "low_health");
    public static class Step {
        public String trigger, action, target, condition, effect;
        public String destination = "impact";
        public double power = 1, radius = 0;
        public int duration = 100, cooldown = 20;
        public Step() {}
        public Step(String trigger, String action, String target) {
            this.trigger = trigger; this.action = action; this.target = target; this.condition = "always";
        }
    }
    public static List<Step> validate(List<Step> proposed, Set<String> capabilities) {
        if (proposed == null) return new ArrayList<>();
        if (proposed.size() > 8) throw new IllegalArgumentException("Ability program exceeds eight actions");
        List<Step> result = new ArrayList<>();
        for (Step step : proposed) {
            if (step == null || !TRIGGERS.contains(step.trigger) || !ACTIONS.contains(step.action)
                    || !TARGETS.contains(step.target))
                throw new IllegalArgumentException("Ability uses an unsupported operation");
            if (step.trigger.equals("projectile_hit") && !capabilities.contains("bow"))
                throw new IllegalArgumentException("Projectile ability requires a bow ingredient");
            if (step.condition == null) step.condition = "always";
            if (!CONDITIONS.contains(step.condition)) throw new IllegalArgumentException("Unsupported ability condition");
            if (step.action.equals("effect")) {
                String effect = step.effect == null ? "" : step.effect;
                if (!effect.contains(":")) effect = "minecraft:" + effect;
                ResourceLocation key = ResourceLocation.tryParse(effect);
                if (key == null || BuiltInRegistries.MOB_EFFECT.getHolder(key).isEmpty())
                    throw new IllegalArgumentException("Unknown potion effect");
                step.effect = effect;
            }
            if (!Double.isFinite(step.power) || !Double.isFinite(step.radius)) throw new IllegalArgumentException("Non-finite ability parameter");
            if (step.destination == null) step.destination = "impact";
            if (!Set.of("impact", "owner").contains(step.destination)) throw new IllegalArgumentException("Unsupported teleport destination");
            step.power = Math.max(0.25, Math.min(8, step.power));
            step.radius = Math.max(0, Math.min(8, step.radius));
            step.duration = Math.max(20, Math.min(1200, step.duration));
            step.cooldown = Math.max(10, Math.min(1200, step.cooldown));
            result.add(step);
        }
        return result;
    }
    public static List<Step> read(String value) {
        try {
            Step[] steps = JSON.fromJson(value, Step[].class);
            if (steps == null || steps.length > 8) return List.of();
            return Arrays.asList(steps);
        } catch (RuntimeException e) { return List.of(); }
    }
}
