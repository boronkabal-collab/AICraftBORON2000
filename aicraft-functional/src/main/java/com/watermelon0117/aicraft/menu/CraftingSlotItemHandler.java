package com.watermelon0117.aicraft.menu;

import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

public class CraftingSlotItemHandler extends SlotItemHandler {
    private final AICraftingTableMenu menu;
    public CraftingSlotItemHandler(AICraftingTableMenu menu, IItemHandler itemHandler, int index, int xPosition, int yPosition) {
        super(itemHandler, index, xPosition, yPosition);
        this.menu=menu;
    }

    @Override
    public void setChanged() {
        super.setChanged();
        // A shift-click can change the existing stack in place, bypassing ItemStackHandler.
        var level = menu.blockEntity.getLevel();
        if (level != null && !level.isClientSide) {
            menu.blockEntity.setChanged();
        }
        this.menu.slotsChanged();
    }
}
