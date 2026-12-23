package com.watermelon0117.aicraft.mixin;
import org.spongepowered.asm.mixin.Mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.inventory.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.crafting.*;
@Mixin(CraftingMenu.class)
public abstract class PersonalCraftingMixin {
 @WrapMethod(method="slotChangedCraftingGrid")
 private static void personalCraft(AbstractContainerMenu menu,Level level,Player player,CraftingContainer input,ResultContainer result,RecipeHolder<CraftingRecipe> recipe,Operation<Void> original){
  com.watermelon0117.aicraft.common.RecipeAccess.as(player,()->{original.call(menu,level,player,input,result,recipe);return null;});
 }
}
