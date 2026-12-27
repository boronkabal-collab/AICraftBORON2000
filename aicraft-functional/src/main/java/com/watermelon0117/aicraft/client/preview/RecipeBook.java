package com.watermelon0117.aicraft.client.preview;

import com.watermelon0117.aicraft.common.RecipeManager;
import com.watermelon0117.aicraft.common.SpecialItemManager;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import com.watermelon0117.aicraft.network.PacketHandler;
import com.watermelon0117.aicraft.network.SPlaceRecipePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** One entry per known arrangement. A null menu denotes the title-screen preview. */
final class RecipeBook {
    private static final int ROWS = 5;
    private static final int X = 121, WIDTH = 270, ROW_HEIGHT = 33;
    private static final List<Example> EXAMPLES = List.of(
        new Example(0, "Клинок прилива",   -1,  6, -1,  8,  6,  8, -1,  9, -1),
        new Example(1, "Реактивные ботинки", 14, -1, 14,  7, -1,  7, 10, -1, 10),
        new Example(2, "Посох отзвуков",   -1,  5, -1, -1,  8, -1, -1,  9, -1),
        new Example(3, "Фонарь углей",     -1, 14, -1, 14, 22, 14, -1, 14, -1),
        new Example(22, "Факел",           -1, 13, -1, -1,  9, -1, -1, -1, -1)
    );
    private record Example(int id, String label, int... grid) {}
    private static String demoIngredient(int id) {
        return switch (id) {
            case 5 -> "Аметист";
            case 6 -> "Алмаз";
            case 7 -> "Железный слиток";
            case 8 -> "Золотой слиток";
            case 9 -> "Палка";
            case 10 -> "Редстоун";
            case 13 -> "Уголь";
            case 14 -> "Медный слиток";
            case 22 -> "Факел";
            default -> "";
        };
    }
    private int page;
    private int catalogPage, nextVariant;
    private ItemStack lastResult;
    private List<ItemStack> catalog;
    private List<RecipeManager.Recipe> indexed;
    private List<List<RecipeManager.Recipe>> variants;

    void opened() {
        if (catalog != null) loadCatalog();
    }

    private void loadCatalog() {
        // These are already public item stacks. Recipes are looked up only in the player's cache.
        catalog = SpecialItemManager.ClientSide.list();
        indexed = null;
    }

    void draw(Ui u, AICraftingTableMenu menu, IntConsumer onDemoRecipe,
              Consumer<ItemStack[]> showPattern, Runnable close) {
        u.block();
        u.g.pose().pushPose();
        try {
            u.g.pose().translate(0, 0, 180);
            u.fill(0, 0, 512, 334, 0xBB030913);
            u.box(106, 25, 300, 284, 0xFF142332, 0xFFB99761);
            u.box(109, 28, 294, 278, 0, 0xFF65533C);
            u.title("Книга рецептов", X, 42, 150, Ui.CREAM);
            if (menu != null) u.button(catalog == null ? "Каталог" : "Рецепты",
                    279, 38, 88, 18, false, true, () -> {
                        if (catalog == null) loadCatalog();
                        else { catalog = null; indexed = null; variants = null; }
                    });
            u.button("×", 373, 38, 18, 18, false, true, close);
            u.fill(X, 65, WIDTH, 1, 0xFF625840);
            u.fill(255, 64, 3, 3, Ui.GOLD);
            if (menu == null) {
                u.text("Выбери рецепт, чтобы заполнить сетку.", X, 75, WIDTH, Ui.MID);
                for (int i = 0; i < EXAMPLES.size(); ++i) {
                    Example example = EXAMPLES.get(i);
                    drawRow(u, i, example, null, true, false, () -> {
                        onDemoRecipe.accept(example.id);
                        close.run();
                    });
                }
                u.text("Доступно без токенов", X, 286, WIDTH, Ui.GOLD);
            } else {
                drawKnown(u, menu, showPattern, close);
            }
        } finally {
            u.g.pose().popPose();
        }
    }

    private void drawKnown(Ui u, AICraftingTableMenu menu, Consumer<ItemStack[]> showPattern, Runnable close) {
        // The server already scopes this cache to the current player. Owner UUIDs aren't sent.
        String mode = menu.blockEntity.mode();
        var known = RecipeManager.ClientSide.CACHE.stream()
            .filter(r -> mode.equals(r.mode) && !r.result.isEmpty() && r.grid.length == 9)
            .toList();
        if (catalog != null) {
            drawCatalog(u, menu, known, showPattern, close);
            return;
        }
        if (known.isEmpty()) {
            page = 0;
            u.center("Пока нет известных рецептов", 256, 150, WIDTH, Ui.CREAM);
            u.center("Создай предмет на этом столе.", 256, 168, WIDTH, Ui.MID);
            return;
        }

        var player = Minecraft.getInstance().player;
        boolean creative = player != null && player.isCreative();
        boolean editable = player != null && !player.isSpectator() && menu.getCarried().isEmpty();
        String hint = !editable ? "Сетка сейчас недоступна."
            : creative ? "Shift + клик заменит содержимое сетки."
            : "Если материалов мало, появится схема.";
        u.text(hint, X, 75, WIDTH, Ui.MID);
        int pages = (known.size() + ROWS - 1) / ROWS;
        page = Math.clamp(page, 0, pages - 1);
        int start = page * ROWS;
        for (int row = 0; row < ROWS && start + row < known.size(); ++row) {
            var recipe = known.get(start + row);
            boolean available = menu.canCraftRecipe(recipe.grid);
            drawRow(u, row, null, recipe, editable, !available && !(creative && Screen.hasShiftDown()),
                    () -> select(menu, recipe, showPattern, close));
        }
        u.text("Доступно без токенов", X, 286, 163, Ui.GOLD);
        pages(u, page, pages, n -> page = n);
    }

    private void drawCatalog(Ui u, AICraftingTableMenu menu, List<RecipeManager.Recipe> known,
                             Consumer<ItemStack[]> showPattern, Runnable close) {
        if (catalog.isEmpty()) {
            u.center("Пока нет созданных предметов", 256, 150, WIDTH, Ui.CREAM);
            return;
        }
        int pages = (catalog.size() + 19) / 20;
        catalogPage = Math.clamp(catalogPage, 0, pages - 1);
        int start = catalogPage * 20;
        var items = catalog.subList(start, Math.min(start + 20, catalog.size()));
        if (!known.equals(indexed)) {
            indexed = known;
            variants = items.stream().map(stack -> known.stream()
                    .filter(r -> RecipeManager.sameIngredient(stack, r.result)).toList()).toList();
        }
        var player = Minecraft.getInstance().player;
        boolean force = player != null && player.isCreative() && Screen.hasShiftDown();
        u.text(force ? "Shift + клик заменит содержимое сетки." : "Каталог предметов · " + catalog.size(),
                X, 75, WIDTH, Ui.MID);
        String hint = "Наведи на предмет";
        for (int i = 0; i < items.size(); ++i) {
            ItemStack stack = items.get(i);
            var choices = variants.get(i);
            int x = X + (i % 5) * 55, y = 91 + (i / 5) * 46;
            boolean hot = u.over(x, y, 50, 42);
            boolean available = force || choices.stream().anyMatch(r -> menu.canCraftRecipe(r.grid));
            int border = choices.isEmpty() ? Ui.LINE : available ? Ui.MINT : Ui.GOLD;
            u.box(x, y, 50, 42, hot ? 0xFF203C41 : 0xFF101D2A, hot ? Ui.CREAM : border);
            u.item(stack, x + 10, y + 6, 30);
            if (hot) {
                u.tooltipItem = stack;
                hint = "Нет личного рецепта";
            }
            if (choices.isEmpty()) continue;
            int k = lastResult != null && RecipeManager.sameIngredient(lastResult, stack)
                    ? nextVariant % choices.size() : 0;
            var recipe = choices.get(k);
            if (hot) hint = (force || menu.canCraftRecipe(recipe.grid) ? "Рецепт " : "Схема ")
                    + (k + 1) + " / " + choices.size();
            u.hit(x, y, 50, 42, () -> {
                if (select(menu, recipe, showPattern, close)) {
                    lastResult = stack;
                    nextVariant = k + 1;
                }
            });
        }
        u.text(hint, X, 286, 163, Ui.GOLD);
        pages(u, catalogPage, pages, n -> { catalogPage = n; indexed = null; });
    }

    private static void pages(Ui u, int page, int count, IntConsumer change) {
        if (count < 2) return;
        u.button("‹", 295, 280, 20, 19, false, page > 0, () -> change.accept(page - 1));
        u.center((page + 1) + " / " + count, 343, 286, 52, Ui.MID);
        u.button("›", 371, 280, 20, 19, false, page + 1 < count, () -> change.accept(page + 1));
    }

    private static boolean select(AICraftingTableMenu menu, RecipeManager.Recipe recipe,
                                  Consumer<ItemStack[]> showPattern, Runnable close) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.containerMenu != menu || player.isSpectator()
            || !menu.getCarried().isEmpty() || !RecipeManager.ClientSide.CACHE.contains(recipe)) return false;
        boolean shift = Screen.hasShiftDown();
        // The server clears the grid before replying to a missing recipe. Show the
        // pattern locally so previewing it never moves items or discards a result.
        if (!(player.isCreative() && shift) && !menu.canCraftRecipe(recipe.grid)) {
            showPattern.accept(recipe.grid);
        } else {
            showPattern.accept(null);
            PacketHandler.sendToServer(new SPlaceRecipePacket(menu.blockEntity.getBlockPos(), recipe.grid, shift));
        }
        close.run();
        return true;
    }

    private void drawRow(Ui u, int row, Example example, RecipeManager.Recipe recipe,
                         boolean active, boolean missing, Runnable select) {
        int y = 91 + row * 37;
        boolean demo = example != null;
        boolean hover = active && u.over(X, y, WIDTH, ROW_HEIGHT);
        u.box(X, y, WIDTH, ROW_HEIGHT, hover ? 0xFF203C41 : 0xFF101D2A,
            hover ? Ui.MINT : 0xFF415260);
        if (demo) u.sprite(example.id, X + 7, y + 5, 23);
        else u.item(recipe.result, X + 7, y + 5, 23);
        String name = demo ? example.label : recipe.result.getHoverName().getString();
        if (!demo && u.over(X, y, 208, ROW_HEIGHT)) u.tooltipItem = recipe.result;
        String kind = missing ? "Мало материалов · Схема"
            : demo && example.id == 22 ? "Обычный крафт"
            : !demo && recipe.shapeless ? "Любая раскладка" : "Личный рецепт";
        u.text(name, X + 37, y + 6, 166, active ? Ui.WHITE : Ui.MID);
        for (int i = 0; i < 9; ++i) {
            int gx = X + 211 + i % 3 * 9, gy = y + 4 + i / 3 * 9;
            u.fill(gx, gy, 7, 7, 0xFF20313F);
            if (u.over(gx - 1, gy - 1, 9, 9)
                && (demo ? example.grid[i] >= 0 : !recipe.grid[i].isEmpty())) {
                kind = demo ? demoIngredient(example.grid[i]) : recipe.grid[i].getHoverName().getString();
                if (!demo) u.tooltipItem = recipe.grid[i];
                u.box(gx - 1, gy - 1, 9, 9, 0, Ui.GOLD);
            }
            if (demo) {
                if (example.grid[i] >= 0) u.sprite(example.grid[i], gx, gy, 7);
            } else if (!recipe.grid[i].isEmpty()) {
                u.item(recipe.grid[i], gx, gy, 7);
            }
        }
        u.text(kind, X + 37, y + 19, 166, missing ? Ui.RED : Ui.MINT);
        if (active) {
            u.center("›", X + 257, y + 12, 12, Ui.GOLD);
            u.hit(X, y, WIDTH, ROW_HEIGHT, select);
        }
    }
}
