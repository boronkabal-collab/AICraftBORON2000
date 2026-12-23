package com.watermelon0117.aicraft.common;

import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

public class ItemStackArray {
    public ItemStack[] items=new ItemStack[9];
    public ItemStackArray() {
        for (int i = 0; i < 9; i++) {
            items[i] = ItemStack.EMPTY;
        }
    }
    public ItemStackArray(AICraftingTableMenu menu){
        for (int i = 0; i < 9; i++)
            items[i] = menu.slots.get(i+1).getItem().copy();
    }
    public ItemStackArray(ItemStack[] items) {
        this();
        if (items == null || items.length != 9)
            throw new IllegalArgumentException();
        for (int i = 0; i < items.length; i++)
            this.items[i] = items[i] == null ? ItemStack.EMPTY : items[i].copy();
    }
    public static ItemStackArray deepCopy(ItemStackArray other){
        ItemStackArray r=new ItemStackArray();
        for (int i = 0; i < 9; i++)
            r.items[i] = other.items[i].copy();
        return r;
    }

    public String[] getDisplayNames() {
        String[] list = new String[9];
        for (int i = 0; i < 9; i++) {
            if (items[i].isEmpty())
                list[i] = "empty";
            else {
                if (MainItem.isMainItem(items[i])) {
                    list[i] = MainItem.getAICraftData(items[i]).getString("name");
                    if (list[i] == null || list[i].isBlank()) {
                        String id = MainItem.getID(items[i]);
                        list[i] = id == null || id.isBlank()
                                ? toTitleCase(BuiltInRegistries.ITEM.getKey(items[i].getItem()).getPath())
                                : id.replaceFirst("__[0-9a-f]{16}$", "");
                    }
                } else
                    list[i] = toTitleCase(BuiltInRegistries.ITEM.getKey(items[i].getItem()).getPath());
            }
        }
        return list;
    }
    public static String toTitleCase(String input) {
        StringBuilder result = new StringBuilder();
        boolean capitalizeNext = true; // capitalize the first character
        for (char c : input.toCharArray()) {
            if (c == '_') {
                result.append(' ');
                capitalizeNext = true; // next char should be capitalized
            } else {
                if (capitalizeNext) {
                    result.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    result.append(c);
                }
            }
        }
        return result.toString();
    }
    public boolean isEmpty(){
        for (int i = 0; i < 9; i++)
            if(!items[i].isEmpty())
                return false;
        return true;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ItemStackArray recipe = (ItemStackArray) o;
        for (int i = 0; i < 9; i++) {
            if (!ItemStack.matches(items[i], recipe.items[i]))
                return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        int result = 1;
        for (ItemStack item : items) {
            result = 31 * result + ItemStack.hashItemAndComponents(item);
            result = 31 * result + item.getCount();
        }
        return result;
    }

    @Override
    public String toString() {
        return "Recipe{" +
                "items=" + Arrays.toString(getDisplayNames()) +
                '}';
    }


}
