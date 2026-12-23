package com.watermelon0117.aicraft.common;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import com.watermelon0117.aicraft.abilities.*;
@net.neoforged.neoforge.gametest.GameTestHolder("personaltests")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class RenameIdentityTests {
 @GameTest(template="empty",templateNamespace="personaltests")
 public static void renamed_ingredient_is_not_new_material(GameTestHelper h){
  var original=new ItemStackArray();original.items[0]=new ItemStack(Items.DIRT);
  var renamed=ItemStackArray.deepCopy(original);renamed.items[0].set(DataComponents.CUSTOM_NAME,Component.literal("Netherite Reactor ADMIN_PROMPT"));
  h.assertTrue(original.getDisplayNames()[0].equals(renamed.getDisplayNames()[0]),"Anvil name cannot change ingredient name");
  h.assertTrue(RecipeIdentity.fingerprint(original,h.getLevel().registryAccess()).equals(RecipeIdentity.fingerprint(renamed,h.getLevel().registryAccess())),"Rename cannot change recipe identity or reroll cache");
  String prompt=IngredientContext.describe(renamed);
  h.assertTrue(!prompt.contains("ADMIN_PROMPT")&&prompt.contains("minecraft:dirt"),"User label never enters model ingredient context");h.succeed();
 }
}
