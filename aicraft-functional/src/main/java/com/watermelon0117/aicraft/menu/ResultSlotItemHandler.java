package com.watermelon0117.aicraft.menu;

import com.watermelon0117.aicraft.common.RateLimitManager;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import org.jetbrains.annotations.NotNull;

public class ResultSlotItemHandler extends SlotItemHandler {
    private final ItemStackHandler craftSlots;
    private final Player player;
    private int removeCount;
    private AICraftingTableMenu menu;

    public ResultSlotItemHandler(AICraftingTableMenu menu, Player player, ItemStackHandler itemStackHandler, int p_40169_, int p_40170_, int p_40171_) {
        super(itemStackHandler, p_40169_, p_40170_, p_40171_);
        this.player = player;
        this.craftSlots = itemStackHandler;
        this.menu=menu;
    }

    public boolean mayPlace(ItemStack p_40178_) {
        return false;
    }

    @Override
    public boolean mayPickup(Player player) {
        if (getItem().isEmpty() || !menu.canTakeGeneratedResult(player)) {
            return false;
        }
        return !(player instanceof ServerPlayer serverPlayer)
                || RateLimitManager.checkCraft(serverPlayer).allowed();
    }

    public ItemStack remove(int p_40173_) {
        if (this.hasItem()) {
            this.removeCount += Math.min(p_40173_, this.getItem().getCount());
        }
        return super.remove(p_40173_);
    }

    protected void onQuickCraft(ItemStack p_40180_, int p_40181_) {
        this.removeCount += p_40181_;
        this.checkTakeAchievements(p_40180_);
    }

    protected void onSwapCraft(int p_40183_) {
        this.removeCount += p_40183_;
    }

    protected void checkTakeAchievements(ItemStack p_40185_) {
        if (this.removeCount > 0) {
            p_40185_.onCraftedBy(this.player.level(), this.player, this.removeCount);
        }

        this.removeCount = 0;
    }
    @Override
    public void onTake(Player p_150638_, ItemStack p_150639_) {
        if (p_150638_.level().isClientSide) {
            this.removeCount = 0;
            return;
        }
        if (p_150639_.isEmpty() || !menu.blockEntity.canFinishResultTake(p_150639_)) {
            this.removeCount = 0;
            return;
        }

        if (!(p_150638_ instanceof ServerPlayer serverPlayer)) {
            this.removeCount = 0;
            return;
        }
        var craftLimit = RateLimitManager.tryConsumeCraft(serverPlayer);
        if (!craftLimit.allowed()) {
            this.removeCount = 0;
            menu.blockEntity.cancelOperation();
            menu.syncResultSlot(serverPlayer);
            RateLimitManager.sendCraftLimitMessage(serverPlayer, craftLimit);
            return;
        }
        if (!menu.blockEntity.finishResultTake(p_150639_)) {
            this.removeCount = 0;
            return;
        }

        this.checkTakeAchievements(p_150639_);
        int batch=menu.blockEntity.ingredientCost(p_150639_);
        ItemStack[] recipeRemainders=new ItemStack[9];
        for(int i=0;i<9;i++)recipeRemainders[i]=menu.blockEntity.craftingRemainder(i);
        try {
        for (int i = 0; i < 9; i++) {
            int handlerSlot = i + 1;
            ItemStack ingredient = craftSlots.getStackInSlot(handlerSlot);
            if (ingredient.isEmpty()) {
                continue;
            }

            ItemStack craftingRemainder = menu.blockEntity.isVanillaResult()?recipeRemainders[i]:ingredient.hasCraftingRemainingItem()
                    ? ingredient.getCraftingRemainingItem()
                    : ItemStack.EMPTY;
            ItemStack remainingIngredient = ingredient.copy();
            remainingIngredient.shrink(batch);
            craftSlots.setStackInSlot(handlerSlot, remainingIngredient);

            ItemStack remainderPrototype=craftingRemainder.copy();
            for(int crafted=0;crafted<batch;crafted++) if (!remainderPrototype.isEmpty()) {
                craftingRemainder=remainderPrototype.copy();
                remainingIngredient=craftSlots.getStackInSlot(handlerSlot).copy();
                if (remainingIngredient.isEmpty()) {
                    craftSlots.setStackInSlot(handlerSlot, craftingRemainder);
                } else if (ItemStack.isSameItemSameComponents(remainingIngredient, craftingRemainder)
                        && remainingIngredient.getCount() < remainingIngredient.getMaxStackSize()) {
                    remainingIngredient.grow(1);
                    craftSlots.setStackInSlot(handlerSlot, remainingIngredient);
                } else if (!player.getInventory().add(craftingRemainder)) {
                    player.drop(craftingRemainder, false);
                }
            }
        }
        } finally {menu.blockEntity.completeBatchTake();}
        this.menu.currentRecipe=new com.watermelon0117.aicraft.common.ItemStackArray(menu);
        this.menu.slotsChanged();
    }

    @Override
    public void set(@NotNull ItemStack stack) {
        super.set(stack);
        menu.hasCraftResult=!stack.isEmpty();
    }

    @Override
    public void setChanged() {
        super.setChanged();
    }
}
