package com.watermelon0117.aicraft.common;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.HolderLookup;
/** Dynamic world recipe bridge. Existing registered recipes always win. */
public final class SavedCraftingRecipe extends CustomRecipe {
 public SavedCraftingRecipe(CraftingBookCategory category){super(category);}
 public static ItemStack[] grid(CraftingInput input) {
  ItemStack[] grid=new ItemStack[9];java.util.Arrays.fill(grid,ItemStack.EMPTY);
  for(int r=0;r<input.height();r++)for(int c=0;c<input.width();c++)grid[r*3+c]=input.getItem(c+r*input.width());return grid;
 }
 public static java.util.Optional<RecipeHolder<CraftingRecipe>> existing(CraftingInput input,Level level) {
  return level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING).stream()
   .filter(r->!(r.value() instanceof SavedCraftingRecipe)&&r.value().matches(input,level)).findFirst();
 }
 @Override public boolean matches(CraftingInput input,Level level) {
  if(input.isEmpty()||existing(input,level).isPresent())return false;
  return !saved(input).isEmpty();
 }
 private static ItemStack saved(CraftingInput input) {
  var grid=grid(input);var result=RecipeManager.get().match(grid,"alchemy");
  return result.isEmpty()?RecipeManager.get().match(grid,"deconstructor"):result;
 }
 @Override public ItemStack assemble(CraftingInput input,HolderLookup.Provider registries){return saved(input).copy();}
 @Override public boolean canCraftInDimensions(int width,int height){return width>=1&&height>=1;}
 @Override public RecipeSerializer<?> getSerializer(){return com.watermelon0117.aicraft.init.RecipeInit.SAVED_CRAFT.get();}
}
