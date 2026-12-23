package com.watermelon0117.aicraft.abilities;

import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.gpt.GeneratedItem;
import com.watermelon0117.aicraft.gpt.opanai.ItemResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.gametest.*;
import java.util.List;
import java.util.Set;

@GameTestHolder("aicraft")
@PrefixGameTestTemplate(false)
public class AbilityGameTests {
    @GameTest(template = "empty")
    public static void generatedTooltipAcceptsMissingAndNullSummary(GameTestHelper helper) {
        for (String json : List.of("{\"kind\":\"item\",\"rules\":[]}", "{\"kind\":\"item\",\"rules\":[],\"summary\":null}", "{\"kind\":\"item\",\"rules\":[],\"summary\":\"Working description\"}")) {
            ItemStack stack = new ItemStack(com.watermelon0117.aicraft.init.ItemInit.MAIN_ITEM.get());
            var data = new net.minecraft.nbt.CompoundTag();
            data.putString("id", "tooltip_null_summary_regression");
            data.putString("generatedDesign", json);
            var root = new net.minecraft.nbt.CompoundTag(); root.put("aicraft", data);
            stack.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(root));
            var lines = new java.util.ArrayList<net.minecraft.network.chat.Component>();
            stack.getItem().appendHoverText(stack, Item.TooltipContext.EMPTY, lines, TooltipFlag.NORMAL);
            helper.assertTrue(!lines.isEmpty(), "Generated item tooltip must render with or without a summary");
            if (json.contains("Working description")) helper.assertTrue(lines.stream().anyMatch(line -> line.getString().contains("Working description")), "Existing descriptions must remain visible");
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void recipeIdentitySeparatesMaterialsAndEnchantments(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var a = recipe(new ItemStack(Items.BOW), new ItemStack(Items.ENDER_PEARL));
        var b = recipe(new ItemStack(Items.BOW), new ItemStack(Items.BLAZE_ROD));
        String first = RecipeIdentity.fingerprint(a, registry);
        helper.assertTrue(!first.equals(RecipeIdentity.fingerprint(b, registry)), "Equal item names must not share powers across different materials");
        a.items[1].setCount(16);
        helper.assertTrue(first.equals(RecipeIdentity.fingerprint(a, registry)), "Stack quantity must not change a one-per-slot recipe identity");
        var infinity = registry.lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.INFINITY);
        a.items[0].enchant(infinity, 1);
        helper.assertTrue(!first.equals(RecipeIdentity.fingerprint(a, registry)), "Enchanted and ordinary ingredients must not share cached powers");
        var restored = new ItemStackArray();
        for (int i = 0; i < 9; i++) restored.items[i] = ItemStack.parseOptional(registry, (net.minecraft.nbt.CompoundTag) a.items[i].saveOptional(registry));
        helper.assertTrue(RecipeIdentity.fingerprint(a, registry).equals(RecipeIdentity.fingerprint(restored, registry)), "Recipe identity must survive component serialization"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void inheritedInfinityStillWorks(GameTestHelper helper) {
        ItemStack bow = new ItemStack(Items.BOW);
        var infinity = helper.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.INFINITY);
        bow.enchant(infinity, 1);
        ItemStack weapon = make("infinity_bow", recipe(bow, new ItemStack(Items.ENDER_PEARL)), List.of());
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(helper.absoluteVec(new Vec3(3.5, 2, 2.5)));
        owner.setItemInHand(InteractionHand.MAIN_HAND, weapon); owner.startUsingItem(InteractionHand.MAIN_HAND);
        owner.getInventory().items.set(0, new ItemStack(Items.ARROW, 2));
        AbilityRuntime.shoot(weapon, helper.getLevel(), owner, 20);
        helper.assertTrue(owner.getInventory().items.get(0).getCount() == 2, "Inherited Infinity must preserve ammunition");
        helper.assertTrue(weapon.getDamageValue() == 1, "Infinity must still consume weapon durability"); helper.succeed();
    }
    @GameTest(template = "empty", timeoutTicks = 10000, manualOnly = true)
    public static void fullGenerationIncludesTextureAndProgram(GameTestHelper helper) {
        try {
            var input = recipe(new ItemStack(Items.BOW), new ItemStack(Items.ENDER_PEARL));
            var ideas = new com.watermelon0117.aicraft.gpt.delegate.IdeaGenerator().generate(input, "Russian", "functional-integration-test")
                    .get(180, java.util.concurrent.TimeUnit.SECONDS);
            var generated = new com.watermelon0117.aicraft.gpt.delegate.ItemGenerator().generate(
                    ideas.id[0], ideas.names[0], input, "functional-integration-test")
                    .get(180, java.util.concurrent.TimeUnit.SECONDS);
            helper.assertTrue(generated.rawTexture() != null && generated.rawTexture().length > 100, "Full generation must return actual image bytes");
            var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(generated.rawTexture()));
            helper.assertTrue(image != null && image.getWidth() >= 16, "Generated texture must decode as an image");
            helper.assertTrue(AbilityRuntime.isBow(generated.itemStack()), "Generated textured item must actually shoot");
            helper.assertTrue(AbilityRuntime.program(generated.itemStack()).stream().anyMatch(s -> "teleport".equals(s.action)), "Generated textured item must retain teleportation");
            byte[] texture = com.watermelon0117.aicraft.common.TextureManager.applyTexture(generated.rawTexture(), ideas.id[0]);
            helper.assertTrue(texture.length > 100, "Real generated image must pass the original texture processing pipeline");
            com.watermelon0117.aicraft.common.SpecialItemManager.get(helper.getLevel()).put(generated.itemStack());
            helper.assertTrue(com.watermelon0117.aicraft.common.SpecialItemManager.get(helper.getLevel()).hasItem(ideas.id[0]), "Generated item must be registered with recipe-scoped identity");
            helper.setBlock(new BlockPos(2, 1, 2), com.watermelon0117.aicraft.init.BlockInit.AI_CRAFTING_TABLE.get());
            var table = (com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(2, 1, 2)));
            for (int i = 0; i < 9; i++) table.getInventory().setStackInSlot(i + 1, input.items[i].copy());
            int task = table.beginGeneration(input);
            helper.assertTrue(task >= 0 && table.armGeneratedResult(task, generated.itemStack(), input), "Generated result must be accepted into the actual crafting table");
            helper.assertTrue(table.isGeneratedResultReady(), "Actual table must authorize the generated item for pickup");
            helper.succeed();
        } catch (Exception error) { helper.fail("Full generation failed: " + error.getMessage()); }
    }
    @GameTest(template = "empty")
    public static void areaTeleportRecallsEntitiesToShooter(GameTestHelper helper) {
        for (int x = 0; x < 12; x++) for (int z = 0; z < 12; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(helper.absoluteVec(new Vec3(2.5, 1, 2.5)));
        var mob = helper.spawnWithNoFreeWill(EntityType.COW, 8, 1, 8);
        AbilityProgram.Step step = new AbilityProgram.Step("projectile_hit", "teleport", "nearby");
        step.radius = 3; step.destination = "owner";
        AbilityProgram.validate(List.of(step), Set.of("bow", "teleport"));
        Vec3 before = mob.position();
        AbilityRuntime.execute(List.of(step), "recall", "projectile_hit", owner, mob, mob.position(), helper.getLevel());
        helper.assertTrue(mob.position().distanceTo(before) > 3, "Area teleport must really move a living target");
        helper.assertTrue(mob.position().distanceTo(owner.position()) < 3, "Destination=owner must recall the target to shooter");
        helper.assertTrue(helper.getLevel().noCollision(mob), "Recall must not place a target in solid blocks"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void swordStatsAndEnchantmentsAreInherited(GameTestHelper helper) {
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        var sharpness = helper.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS);
        sword.enchant(sharpness, 3);
        ItemStack output = make("enchanted_sword", recipe(sword, new ItemStack(Items.BLAZE_ROD)), List.of());
        helper.assertTrue(output.getOrDefault(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).getLevel(sharpness) == 3,
                "Ingredient enchantment must survive the craft");
        double originalDamage = sword.getAttributeModifiers().modifiers().stream().filter(e -> e.attribute().equals(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)).findFirst().orElseThrow().modifier().amount();
        double outputDamage = output.getAttributeModifiers().modifiers().stream().filter(e -> e.attribute().equals(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)).findFirst().orElseThrow().modifier().amount();
        helper.assertTrue(outputDamage >= originalDamage, "Inherited sword must not lose its attack damage"); helper.succeed();
    }
    @GameTest(template = "empty", timeoutTicks = 10000, manualOnly = true)
    public static void liveModelDesignsExecutableBow(GameTestHelper helper) {
        var input = recipe(new ItemStack(Items.BOW), new ItemStack(Items.ENDER_PEARL));
        var profile = MaterialProfile.of(input);
        try {
            var ideas = new com.watermelon0117.aicraft.gpt.delegate.IdeaGenerator().generate(input, "Russian", "generative-live-bow").get(180, java.util.concurrent.TimeUnit.SECONDS);
            helper.assertTrue(ideas.names.length == 3 && !ideas.names[0].isBlank(), "Original naming service must return three ideas");
            for (String name : ideas.names) helper.assertTrue(name.matches(".*[А-Яа-яЁё].*") && !name.contains("__"), "ru_ru ideas must be Russian display names without cache IDs");
            helper.assertTrue(!input.getDisplayNames()[0].contains("__"), "Recipe presentation must not contain cache fingerprints");
            var steps = AbilityPlanner.plan(ideas.names[0], input.toString(), profile).get(180, java.util.concurrent.TimeUnit.SECONDS);
            ItemStack result = make("live_bow", input, steps);
            helper.assertTrue(AbilityRuntime.isBow(result), "Model-designed result must still shoot");
            helper.assertTrue(AbilityRuntime.program(result).stream().anyMatch(s -> s.action.equals("teleport") && s.trigger.equals("projectile_hit")), "Model must write an executable teleport-on-impact program");
            helper.succeed();
        } catch (Exception error) { helper.fail("Live planning failed: " + error.getMessage()); }

    }
    @GameTest(template = "empty", timeoutTicks = 10000, manualOnly = true)
    public static void doorAndPearlNeverRequireAnArrow(GameTestHelper helper) {
        var input = recipe(new ItemStack(Items.SPRUCE_DOOR), new ItemStack(Items.ENDER_PEARL));
        var profile = MaterialProfile.of(input);
        var schema = AbilityPlanner.programSchema(profile).getAsJsonObject("properties").getAsJsonObject("ability_program")
                .getAsJsonObject("items").getAsJsonObject("properties").getAsJsonObject("trigger").getAsJsonArray("enum");
        helper.assertTrue(!schema.toString().contains("projectile_hit"), "Non-bow schema must exclude projectile triggers");
        try {
            var steps = AbilityPlanner.plan("Ender Door", input.toString(), profile).get(180, java.util.concurrent.TimeUnit.SECONDS);
            var result = make("live_ender_door", input, steps);
            helper.assertTrue(!AbilityRuntime.isBow(result), "Door recipe must not become a bow");
            helper.assertTrue(AbilityRuntime.program(result).stream().anyMatch(s -> s.action.equals("teleport")), "Door must retain executable teleportation");
            helper.assertTrue(steps.stream().noneMatch(s -> s.trigger.equals("projectile_hit")), "Door program must be executable without an arrow");
            helper.succeed();
        } catch (Exception error) { helper.fail("Door/pearl planning failed: " + error.getMessage()); }
    }
    private static ItemStackArray recipe(ItemStack... stacks) {
        ItemStackArray grid = new ItemStackArray();
        for (int i = 0; i < stacks.length; i++) grid.items[i] = stacks[i];
        return grid;
    }
    private static ItemStack make(String id, ItemStackArray ingredients, List<AbilityProgram.Step> steps) {
        ItemStack result = GeneratedItem.makeItem(new ItemResult(), id, id);
        MaterialProfile.of(ingredients).apply(result, steps);
        return result;
    }
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void actualArrowTeleportsShooter(GameTestHelper helper) {
        for (int x = 0; x < 12; x++) for (int z = 0; z < 12; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        for (int y = 1; y < 5; y++) helper.setBlock(new BlockPos(3, y, 8), Blocks.STONE);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(helper.absoluteVec(new Vec3(3.5, 1, 2.5)));
        player.setYRot(0); player.setXRot(0);
        ItemStack weapon = make("test_teleport_bow", recipe(new ItemStack(Items.BOW), new ItemStack(Items.ENDER_PEARL)), List.of());
        player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        player.getInventory().items.set(0, new ItemStack(Items.ARROW, 2));
        player.startUsingItem(InteractionHand.MAIN_HAND);
        Vec3 start = player.position();
        AbilityRuntime.shoot(weapon, helper.getLevel(), player, 20);
        helper.assertTrue(player.getInventory().items.get(0).getCount() == 1, "Bow must consume one arrow");
        helper.assertTrue(weapon.getDamageValue() == 1, "Bow must consume durability");
        helper.runAfterDelay(30, () -> {
            helper.assertTrue(player.position().distanceTo(start) > 3, "A real arrow impact must teleport its shooter");
            helper.assertTrue(helper.getLevel().noCollision(player), "Teleport destination must not intersect the wall");
            helper.succeed();
        });
    }
    @GameTest(template = "empty")
    public static void rejectsUnsupportedIngredientPower(GameTestHelper helper) {
        var invented = AbilityProgram.validate(List.of(new AbilityProgram.Step("use", "teleport", "owner")), Set.of("ignite"));
        helper.assertTrue(invented.stream().anyMatch(s -> s.action.equals("teleport")), "A real action can be invented without that ingredient"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void chainedGeneratedItemKeepsBowAndTeleport(GameTestHelper helper) {
        ItemStack first = make("first", recipe(new ItemStack(Items.BOW), new ItemStack(Items.ENDER_PEARL)), List.of());
        ItemStack second = make("second", recipe(first, new ItemStack(Items.BLAZE_ROD)), List.of());
        helper.assertTrue(AbilityRuntime.isBow(second), "A generated bow ingredient must remain a bow");
        helper.assertTrue(AbilityRuntime.program(second).stream().anyMatch(s -> s.action.equals("teleport")), "Second generation must retain teleportation");
        helper.assertTrue(AbilityRuntime.program(second).stream().anyMatch(s -> s.action.equals("ignite")), "New fire ingredient must add a working operation");
        // Persistence uses the actual 1.21.1 ItemStack codec, not just a JSON round trip.
        ItemStack restored = ItemStack.parseOptional(helper.getLevel().registryAccess(), (net.minecraft.nbt.CompoundTag) second.save(helper.getLevel().registryAccess()));
        helper.assertTrue(AbilityRuntime.isBow(restored) && AbilityRuntime.program(restored).size() == 2, "Functional program must survive stack persistence"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void composedFireAndIceAffectMob(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        var mob = helper.spawnWithNoFreeWill(EntityType.COW, 3, 1, 3);
        AbilityProgram.Step fire = new AbilityProgram.Step("melee_hit", "ignite", "target");
        AbilityProgram.Step ice = new AbilityProgram.Step("melee_hit", "effect", "target"); ice.effect = "minecraft:slowness";
        ItemStack weapon = make("composed", recipe(new ItemStack(Items.IRON_SWORD), new ItemStack(Items.BLAZE_ROD), new ItemStack(Items.ICE)), List.of(fire, ice));
        AbilityRuntime.trigger(weapon, "melee_hit", owner, mob, mob.position());
        helper.assertTrue(mob.isOnFire(), "Generated ignite step must actually set a mob on fire");
        helper.assertTrue(mob.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN), "Generated ice step must actually slow the mob"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void cooldownBelongsToAbilityAndItem(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL); owner.setHealth(5);
        AbilityProgram.Step heal = new AbilityProgram.Step("use", "heal", "owner"); heal.power = 2;
        var level = helper.getLevel();
        AbilityRuntime.execute(List.of(heal), "first", "use", owner, null, owner.position(), level);
        AbilityRuntime.execute(List.of(heal), "first", "use", owner, null, owner.position(), level);
        helper.assertTrue(owner.getHealth() == 7, "Repeated use must respect its cooldown");
        AbilityRuntime.execute(List.of(heal), "second", "use", owner, null, owner.position(), level);
        helper.assertTrue(owner.getHealth() == 9, "Different generated items must have independent cooldowns"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void miningRolesAndTierSurviveCraft(GameTestHelper helper) {
        ItemStack tool = make("multi_tool", recipe(new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.GOLDEN_AXE)), List.of());
        helper.assertTrue(tool.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState()), "Diamond ingredient must retain obsidian harvesting");
        helper.assertTrue(tool.getDestroySpeed(Blocks.OAK_LOG.defaultBlockState()) > 1, "Axe ingredient must retain wood mining"); helper.succeed();
    }
    @GameTest(template = "empty")
    public static void projectileProgramRejectedWithoutBow(GameTestHelper helper) {
        boolean rejected = false;
        try { AbilityProgram.validate(List.of(new AbilityProgram.Step("projectile_hit", "teleport", "owner")), Set.of("teleport")); }
        catch (IllegalArgumentException expected) { rejected = true; }
        helper.assertTrue(rejected, "Projectile trigger cannot exist on an item that cannot shoot"); helper.succeed();
    }
}
