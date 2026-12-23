package com.watermelon0117.aicraft.abilities;

import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import java.util.List;

public final class AbilityDesign {
    public static final String INSTRUCTIONS = """
        In addition to the existing item JSON fields, return ability_program: an array of 1-8 executable steps.
        Each step: {"trigger":"projectile_hit", "action":"teleport", "target":"owner", "condition":"always", "power":1, "radius":0, "duration":100, "cooldown":40}.
        Triggers: use (right click aimed at a point), melee_hit, projectile_hit (requires bow capability), consume (requires edible), mine (requires mining tool).
        Actions: teleport, ignite, heal, knockback, effect, explode, pull, lightning.
        Each action MUST be supplied by the actual ingredient capabilities listed above. Never invent unsupported operations.
        Targets: owner (user/shooter), target (struck living entity), nearby (entities within radius of impact, excluding owner).
        Conditions: always, sneaking (owner), burning (struck target), low_health (owner below half health).
        power 0.25-8, radius 0-8 blocks, duration 20-1200 ticks, cooldown 10-1200 ticks. Each step has its own cooldown.
        effect requires an extra "effect":"minecraft:effect_id" field, and exactly that effect must be in the ingredient capabilities.
        Teleport moves chosen entities to safe ground beside destination. Extra field destination: impact (default) or owner.
        target=nearby + destination=owner recalls entities around the arrow impact to the shooter. radius controls the affected area.
        Explode creates a damaging explosion, without destroying blocks. Lightning creates a real lightning strike.
        Pull attracts dropped items at the impact point to the owner. Heal restores hearts (power in half-hearts).
        Compose NEW mechanics from multiple steps, targets, conditions and triggers. Design behavior first, then coherent appearance.
        Preserve the important ingredient functions. Bow ingredients must still shoot arrows; tool ingredients keep their tool roles.
        Example Bow + Ender Pearl: projectile_hit -> teleport owner to arrow impact. Bow + fire material + potion:
        projectile_hit -> ignite target; projectile_hit -> inherited potion effect nearby, radius 3.
        Never claim a capability absent from the executable program. If ingredients have no executable capability, return an empty array.
        """;
    public static void tooltip(ItemStack stack, List<Component> tooltip) {
        if (MainItem.getAICraftData(stack).getBoolean("isBow"))
            tooltip.add(Component.literal("Лук: удерживай ПКМ для натяжения; расходует стрелы.").withStyle(ChatFormatting.AQUA));
        var design = GeneratedDesign.read(stack);
        for (AbilityProgram.Step step : AbilityRuntime.program(stack)) {
            if (design != null && design.rules.stream().anyMatch(r -> r.event.equals(step.trigger))) continue;
            String when = switch (step.trigger) {
                case "projectile_hit" -> "При попадании стрелы";
                case "melee_hit" -> "При ударе";
                case "consume" -> "После еды";
                case "mine" -> "При добыче блока";
                default -> "ПКМ";
            };
            String action = switch (step.action) {
                case "teleport" -> "owner".equals(step.destination) ? "телепортация к владельцу" : "телепортация к точке попадания";
                case "ignite" -> "поджигание";
                case "heal" -> "лечение";
                case "knockback" -> "отбрасывание";
                case "effect" -> "эффект " + step.effect;
                case "explode" -> "взрыв без разрушения блоков";
                case "pull" -> "притягивание выпавших предметов";
                case "lightning" -> "удар молнии";
                default -> step.action;
            };
            String target = switch (step.target) {
                case "owner" -> "владельца";
                case "nearby" -> "в радиусе " + step.radius + " м";
                default -> "цели";
            };
            String condition = switch (step.condition == null ? "always" : step.condition) {
                case "sneaking" -> "; при приседании";
                case "burning" -> "; если цель горит";
                case "low_health" -> "; если здоровье ниже половины";
                default -> "";
            };
            tooltip.add(Component.literal(when + ": " + action + " " + target + condition + ".").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("Сила " + step.power + "; перезарядка " + step.cooldown / 20.0 + " с.").withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
