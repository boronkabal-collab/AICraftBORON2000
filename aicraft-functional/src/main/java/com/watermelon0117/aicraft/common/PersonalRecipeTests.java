package com.watermelon0117.aicraft.common;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.*;
import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
@net.neoforged.neoforge.gametest.GameTestHolder("personaltests")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class PersonalRecipeTests {
 @GameTest(template="empty",templateNamespace="personaltests")
 public static void personal_recipes(GameTestHelper h){
  var a=NativeTestSupport.player(h,new BlockPos(1,1,1));var b=NativeTestSupport.player(h,new BlockPos(2,1,1));
  var grid=new ItemStackArray();grid.items[0]=new ItemStack(Items.PHANTOM_MEMBRANE);grid.items[4]=new ItemStack(Items.AMETHYST_SHARD);
  var manager=RecipeManager.get();manager.addRecipe(new ItemStack(Items.DIAMOND),grid.items,false,"alchemy",a.getUUID());
  h.assertTrue(manager.match(grid.items,"alchemy",a.getUUID()).is(Items.DIAMOND),"Creator can craft own recipe");
  h.assertTrue(manager.match(grid.items,"alchemy",b.getUUID()).isEmpty(),"Other player cannot craft it");
  h.assertTrue(manager.match(grid.items,"alchemy").isEmpty(),"No actor fails closed");
  manager.addRecipe(new ItemStack(Items.EMERALD),grid.items,false,"alchemy",b.getUUID());
  h.assertTrue(manager.match(grid.items,"alchemy",a.getUUID()).is(Items.DIAMOND)&&manager.match(grid.items,"alchemy",b.getUUID()).is(Items.EMERALD),"Same grid has independent results");
  h.assertTrue(manager.recipesFor(a.getUUID()).size()==1&&manager.recipesFor(b.getUUID()).size()==1,"Sync payloads contain only own recipes");
  var saved=RecipeManager.ServerSide.data().save(new net.minecraft.nbt.CompoundTag(),h.getLevel().registryAccess());
  var loaded=RecipeSavedData.load(saved,h.getLevel().registryAccess());
  h.assertTrue(loaded.recipes.stream().anyMatch(r->a.getUUID().equals(r.owner))&&loaded.recipes.stream().anyMatch(r->b.getUUID().equals(r.owner)),"Ownership persists after save/load");
  var workbenchA=new CraftingMenu(1,a.getInventory(),ContainerLevelAccess.create(h.getLevel(),h.absolutePos(new BlockPos(1,1,1))));
  var workbenchB=new CraftingMenu(2,b.getInventory(),ContainerLevelAccess.create(h.getLevel(),h.absolutePos(new BlockPos(1,1,1))));
  for(int i=0;i<9;i++){workbenchA.slots.get(i+1).set(grid.items[i].copy());workbenchB.slots.get(i+1).set(grid.items[i].copy());}
  h.assertTrue(workbenchA.slots.get(0).getItem().is(Items.DIAMOND)&&workbenchB.slots.get(0).getItem().is(Items.EMERALD),"Real vanilla workbenches resolve per-player recipes");
  var output=workbenchA.slots.get(0);var taken=output.remove(1);output.onTake(a,taken);
  h.assertTrue(workbenchA.slots.get(1).getItem().isEmpty()&&workbenchA.slots.get(5).getItem().isEmpty(),"Vanilla output consumes materials");
  a.inventoryMenu.slots.get(1).set(grid.items[0].copy());a.inventoryMenu.slots.get(4).set(grid.items[4].copy());
  b.inventoryMenu.slots.get(1).set(grid.items[0].copy());b.inventoryMenu.slots.get(4).set(grid.items[4].copy());
  h.assertTrue(a.inventoryMenu.slots.get(0).getItem().is(Items.DIAMOND)&&b.inventoryMenu.slots.get(0).getItem().is(Items.EMERALD),"Inventory 2x2 crafting respects recipe owner");
  b.getInventory().add(new ItemStack(Items.DIAMOND));
  h.assertTrue(manager.match(grid.items,"alchemy",b.getUUID()).is(Items.EMERALD),"Receiving creator's output does not teach its recipe");
  var tablePos=new BlockPos(2,1,2);h.setBlock(tablePos,com.watermelon0117.aicraft.init.BlockInit.AI_CRAFTING_TABLE.get());
  var table=(com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity)h.getBlockEntity(tablePos);
  table.recipePlayer=a;for(int i=0;i<9;i++)table.getInventory().setStackInSlot(i+1,grid.items[i].copy());
  h.assertTrue(table.restoreKnownRecipe()&&table.getInventory().getStackInSlot(0).is(Items.DIAMOND),"AI table resolves creator recipe");
  table.recipePlayer=b;h.assertTrue(table.beginGeneration(grid)<0&&table.resultOwner.equals(a.getUUID()),"Busy result ownership cannot be stolen");
  table.cancelOperation();table.recipePlayer=b;
  h.assertTrue(table.restoreKnownRecipe()&&table.getInventory().getStackInSlot(0).is(Items.EMERALD),"Shared AI table resolves next player's recipe");
  h.assertTrue(RecipeAccess.current()==null,"Crafting context cleared after callbacks");
  System.out.println("PERSONAL_RECIPES_PASS");h.succeed();
 }
}
