package com.watermelon0117.aicraft.common;

import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.network.CSyncRecipesPacket;
import com.watermelon0117.aicraft.network.PacketHandler;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.util.thread.EffectiveSide;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class RecipeManager {
    /* в”Ђв”Ђ helpers в”Ђв”Ђ */
    public static boolean sameIngredient(ItemStack first,ItemStack second) {
        if(first.isEmpty()||second.isEmpty())return first.isEmpty()&&second.isEmpty();
        if(MainItem.isMainItem(first)&&MainItem.isMainItem(second)) {
            String id=MainItem.getID(first);
            if(id!=null&&!id.isBlank())return ItemStack.isSameItem(first,second)&&id.equals(MainItem.getID(second));
        }
        return ItemStack.isSameItemSameComponents(first,second);
    }
    private static String key(ItemStack s) {
        if(!s.isEmpty()&&MainItem.isMainItem(s)) {
            String id=MainItem.getID(s);if(id!=null&&!id.isBlank())return BuiltInRegistries.ITEM.getKey(s.getItem())+"|generated:"+id;
        }
        return s.isEmpty() ? "" :
                BuiltInRegistries.ITEM.getKey(s.getItem()) + s.getComponentsPatch().toString();
    }

    private static ItemStack[] sortShapeless(ItemStack[] in) {
        ItemStack[] sorted = Arrays.stream(in)
                .filter(s -> s != null && !s.isEmpty())
                .sorted(Comparator.comparing(RecipeManager::key))
                .map(ItemStack::copy)
                .limit(9)
                .toArray(ItemStack[]::new);
        ItemStack[] result = new ItemStack[9];
        Arrays.fill(result, ItemStack.EMPTY);
        System.arraycopy(sorted, 0, result, 0, sorted.length);
        return result;
    }
    private static ItemStack[] normShaped(ItemStack[] g) {
        int minR = 3, minC = 3, maxR = -1, maxC = -1;
        for (int i = 0; i < 9; i++)
            if (!g[i].isEmpty()) {
                int r = i / 3, c = i % 3;
                minR = Math.min(minR, r); maxR = Math.max(maxR, r);
                minC = Math.min(minC, c); maxC = Math.max(maxC, c);
            }
        ItemStack[] o = new ItemStack[9]; Arrays.fill(o, ItemStack.EMPTY);
        if (maxR < 0) return o;
        for (int r = minR; r <= maxR; r++)
            for (int c = minC; c <= maxC; c++)
                o[(r - minR) * 3 + (c - minC)] = g[r * 3 + c];
        return o;
    }

    /* в”Ђв”Ђ recipe POJO в”Ђв”Ђ */

    public static final class Recipe {
        public final java.util.UUID owner;
        public final boolean shapeless;
        public final String mode;
        public final ItemStack result;
        public final ItemStack[] grid; // len 9

        public Recipe(ItemStack res, ItemStack[] grid, boolean shapeless) {
            this(res,grid,shapeless,"alchemy");
        }
        public Recipe(ItemStack res,ItemStack[] grid,boolean shapeless,String mode) {
            this(res,grid,shapeless,mode,RecipeAccess.current());
        }
        public Recipe(ItemStack res,ItemStack[] grid,boolean shapeless,String mode,java.util.UUID owner) {
            this.owner=owner;
            this.mode=mode;
            this.shapeless = shapeless;
            this.result = res;
            ItemStack[] normalized = new ItemStackArray(grid).items;
            this.grid = shapeless ? sortShapeless(normalized) : normalized;
        }

        boolean match(ItemStack[] in) {
            in = new ItemStackArray(in).items;
            if (shapeless) {
                ItemStack[] cmp = sortShapeless(in);
                for (int i = 0; i < 9; i++)
                    if (!sameIngredient(grid[i], cmp[i]))
                        return false;
                return true;
            } else {
                ItemStack[] a = normShaped(grid);
                ItemStack[] b = normShaped(in);
                for (int i = 0; i < 9; i++)
                    if (!sameIngredient(a[i], b[i]))
                        return false;
                return true;
            }
        }
    }

    /* в”Ђв”Ђ public API (identical names / params) в”Ђв”Ђ */
    public static ItemStack callRecipeManager(CraftingContainer container, Level level){
        ItemStack result;
        CraftingInput input = container.asCraftInput();
        Optional<RecipeHolder<CraftingRecipe>> optional = level.getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, input, level);
        if (optional.isPresent()) {
            CraftingRecipe craftingrecipe = optional.get().value();
            result = craftingrecipe.assemble(input, level.registryAccess());
            if (craftingrecipe instanceof RepairItemRecipe && MainItem.isMainItem(result)) {
                //already has 2 item and are all main item
                ItemStack stack1 = null, stack2 = null;
                for (int i = 0; i < 9; i++)
                    if (!container.getItem(i).isEmpty())
                        stack1 = container.getItem(i);
                for (int i = 8; i >= 0; i--)
                    if (!container.getItem(i).isEmpty())
                        stack2 = container.getItem(i);
                if (MainItem.getID(stack1).contentEquals(MainItem.getID(stack2))) {
                    ItemStack ret = stack1.copy();
                    ret.setDamageValue(Math.min(stack1.getMaxDamage(),
                            stack1.getDamageValue() + stack2.getDamageValue() - stack1.getMaxDamage()));
                    return ret;
                }
                return ItemStack.EMPTY;
            }
        } else {
            ItemStack[] itemStacks = new ItemStack[9];
            for (int i = 0; i < 9; i++)
                itemStacks[i] = container.getItem(i);
            result = RecipeManager.get().match(itemStacks);
        }
        return result;
    }
    public ItemStack match(ItemStack[] g) {return match(g,"alchemy");}
    public ItemStack match(ItemStack[] g,String mode) {return match(g,mode,RecipeAccess.current());}
    public ItemStack match(ItemStack[] g,String mode,java.util.UUID owner) {
        final var normalized = new ItemStackArray(g).items;
        return backing().stream()
                .filter(r -> accessible(r,owner) && r.mode.equals(mode) && r.match(normalized)).map(r -> r.result.copy())
                .findFirst().orElse(ItemStack.EMPTY);
    }

    public void addRecipe(ItemStack result, ItemStack[] g, boolean shapeless) {addRecipe(result,g,shapeless,"alchemy");}
    public void addRecipe(ItemStack result, ItemStack[] g, boolean shapeless,String mode) {addRecipe(result,g,shapeless,mode,RecipeAccess.current());}
    public void addRecipe(ItemStack result,ItemStack[] g,boolean shapeless,String mode,java.util.UUID owner) {
        checkServer();
        g = new ItemStackArray(g).items;
        ItemStack[] stored = shapeless ? sortShapeless(g) : Arrays.copyOf(g, 9);
        for (int i = 0; i < stored.length; i++) {
            if (!stored[i].isEmpty()) {
                stored[i] = stored[i].copy(); // make our own copy first
                stored[i].setCount(1);        // вЂ¦then force stack-size to 1
            }
        }
        ItemStack resCopy=result.copy();
        resCopy.setCount(1);
        Recipe replacement = new Recipe(resCopy, stored, shapeless,mode,owner);
        List<Recipe> recipes = backing();
        for (int i = 0; i < recipes.size(); i++) {
            Recipe existing = recipes.get(i);
            if (Objects.equals(existing.owner,owner) && existing.mode.equals(mode) && existing.shapeless == shapeless && sameResultIdentity(existing.result, resCopy)
                    && existing.match(stored)) {
                recipes.set(i, replacement);
                dirtyAndSync();
                return;
            }
        }
        recipes.add(replacement);
        dirtyAndSync();
    }

    private static boolean sameResultIdentity(ItemStack first, ItemStack second) {
        if (MainItem.isMainItem(first) && MainItem.isMainItem(second)) {
            return Objects.equals(MainItem.getID(first), MainItem.getID(second));
        }
        return ItemStack.isSameItemSameComponents(first, second);
    }

    public void removeItem(String id) {
        checkServer();
        backing().removeIf(r -> (MainItem.isMainItem(r.result) && id.equals(MainItem.getID(r.result))) ||
                        Arrays.stream(r.grid).anyMatch(s -> MainItem.isMainItem(s) && id.equals(MainItem.getID(s))));
        dirtyAndSync();
    }

    public List<ItemStack[]> getRecipesForItem(ItemStack t) {return getRecipesForItem(t,"alchemy");}
    public List<ItemStack[]> getRecipesForItem(ItemStack t,String mode) {return getRecipesForItem(t,mode,RecipeAccess.current());}
    public List<ItemStack[]> getRecipesForItem(ItemStack t,String mode,java.util.UUID owner) {
        if (t == null || t.isEmpty()) return List.of();
        List<ItemStack[]> out = new ArrayList<>();
        backing().forEach(r -> {
            if (accessible(r,owner) && r.mode.equals(mode) && sameIngredient(r.result, t))
                out.add(Arrays.copyOf(r.grid, 9));
        });
        return out;
    }

    public boolean itemIsShapeless(ItemStack t) {
        return t != null && !t.isEmpty() && backing().stream()
                        .anyMatch(r -> accessible(r,RecipeAccess.current()) && r.shapeless && sameIngredient(r.result, t));
    }

    public boolean isKnownRecipe(ItemStack[] grid) {return isKnownRecipe(grid,"alchemy");}
    public boolean isKnownRecipe(ItemStack[] grid,String mode) {return isKnownRecipe(grid,mode,RecipeAccess.current());}
    public boolean isKnownRecipe(ItemStack[] grid,String mode,java.util.UUID owner) {
        if (grid == null || grid.length != 9) {
            return false;
        }
        return backing().stream().anyMatch(recipe -> accessible(recipe,owner)&&recipe.mode.equals(mode)&&recipe.match(grid));
    }

    private static boolean accessible(Recipe r,java.util.UUID owner) {
        return !isServer() || owner!=null && owner.equals(r.owner);
    }
    public List<Recipe> recipesFor(java.util.UUID owner) {
        return backing().stream().filter(r->owner!=null && owner.equals(r.owner)).toList();
    }

    // Syncing part
    public static RecipeManager get() {
        if (!isServer())
            return RecipeManager.ClientSide.INSTANCE;          // client singleton
        return RecipeManager.ServerSide.INSTANCE;              // server singleton (initialised in FMLServerStartingEvent)
    }
    private List<RecipeManager.Recipe> backing() {
        return !isServer() ? ClientSide.CACHE : ServerSide.data().recipes;
    }

    private void dirtyAndSync() {
        if (isServer()) {
            ServerSide.data().setDirty();
            for(var player:ServerSide.SERVER.getPlayerList().getPlayers())
                PacketHandler.sendToPlayer(new CSyncRecipesPacket(recipesFor(player.getUUID())),player);
        }
    }

    private static void checkServer() {
        if (!isServer())
            throw new UnsupportedOperationException("Cannot mutate RecipeManager on the client");
    }
    private static boolean isServer() {
        return EffectiveSide.get() == LogicalSide.SERVER;
    }
    public static final class ClientSide {
        private static final RecipeManager INSTANCE = new RecipeManager();
        public static final List<RecipeManager.Recipe> CACHE = new ArrayList<>();
        /* Packet handler fills the cache */
        public static void refill(List<RecipeManager.Recipe> fresh) {
            CACHE.clear();
            CACHE.addAll(fresh);
        }
    }
    public static final class ServerSide {
        private static RecipeManager INSTANCE;
        private static MinecraftServer SERVER;
        public static void init(MinecraftServer srv) {
            SERVER = srv;
            INSTANCE = new RecipeManager();
        }
        public static RecipeSavedData data() {
            return RecipeSavedData.get(SERVER);
        }
    }
}
