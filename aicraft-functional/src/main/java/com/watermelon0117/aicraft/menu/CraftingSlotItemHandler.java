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
        this.menu.slotsChanged();
    }
}
