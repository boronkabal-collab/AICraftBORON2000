package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import com.watermelon0117.aicraft.common.GenerationAllowance;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.common.RateLimitManager;
import com.watermelon0117.aicraft.common.RecipeManager;
import com.watermelon0117.aicraft.common.SpecialItemManager;
import com.watermelon0117.aicraft.common.TextureManager;
import com.watermelon0117.aicraft.gpt.GeneratedItem;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.gpt.delegate.ItemGenerator;
import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class SSelectIdeaPacket implements CustomPacketPayload {
    public static final Type<SSelectIdeaPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "select_idea"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SSelectIdeaPacket> STREAM_CODEC =
            StreamCodec.ofMember(SSelectIdeaPacket::encode, SSelectIdeaPacket::new);

    private final BlockPos pos;
    private final String id;
    private final String name;
    private final ItemStack[] recipe;
    private final boolean override;

    public SSelectIdeaPacket(BlockPos pos, String id, String name, ItemStack[] recipe, boolean override) {
        this.pos = pos;
        this.id = id == null ? "" : id;
        this.name = name == null ? "" : name;
        this.recipe = new ItemStackArray(recipe).items;
        this.override = override;
    }

    private SSelectIdeaPacket(RegistryFriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        this.id = buf.readUtf(256);
        this.name = buf.readUtf(512);
        ItemStack[] recipe = new ItemStack[9];
        for (int i = 0; i < 9; i++)
            recipe[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        this.recipe = recipe;
        this.override = buf.readBoolean();
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeUtf(id, 256);
        buf.writeUtf(name, 512);
        for (int i = 0; i < 9; i++)
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe[i]);
        buf.writeBoolean(override);
    }

    public void handle(IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && !player.level().isClientSide) {
            if (!(player.containerMenu instanceof AICraftingTableMenu menu) || !menu.isFor(pos)
                    || !menu.submittedRecipeMatches(recipe)) {
                return;
            }

            AICraftingTableBlockEntity be = menu.blockEntity;
            ItemStackArray serverRecipe = menu.copyInputGrid();
            var craftLimit = RateLimitManager.checkCraft(player);
            if (!craftLimit.allowed()) {
                PacketHandler.sendToPlayer(CGenIdeaPacket.craftRateLimit(
                        pos, serverRecipe.items, craftLimit.retryAfterMillis()), player);
                return;
            }
            String selectedID = id;
            String selectedName = name;
            ItemStack resultBeingRegenerated = ItemStack.EMPTY;

            if (override) {
                if (!be.isGeneratedResultReady()) {
                    return;
                }
                ItemStack currentResult = be.getInventory().getStackInSlot(0);
                resultBeingRegenerated = currentResult.copy();
                selectedID = MainItem.getID(currentResult);
                selectedName = currentResult.getHoverName().getString();
            } else if (be.getProgress() != 0 || !be.getInventory().getStackInSlot(0).isEmpty()) {
                sendRequestError(player, pos, serverRecipe, "The AI crafting table is busy.");
                return;
            }

            if (selectedID == null || selectedID.isBlank() || selectedName == null || selectedName.isBlank()) {
                return;
            }

            // Check before consuming a choice or clearing a result during regeneration.
            ServerLevel level = player.serverLevel();
            String resultID = override ? selectedID : selectedID + "_p" + player.getUUID().toString().replace("-", "");
            ItemStack vanilla = com.watermelon0117.aicraft.common.VanillaItemNames.find(selectedName);
            boolean cached = !override && vanilla.isEmpty() && SpecialItemManager.get(level).hasItem(resultID);
            if (vanilla.isEmpty() && !cached && GenerationAllowance.exhausted(player)) {
                sendRequestError(player, pos, serverRecipe, GenerationAllowance.MESSAGE);
                return;
            }
            if (override) {
                menu.invalidateIdeaRequest();
            } else {
                // Server-side selection validates both the exact ID and name before any delivery.
                var selection = menu.consumePendingIdea(selectedID, selectedName);
                if (selection == null || !selection.recipe().equals(serverRecipe)) {
                    sendRequestError(player, pos, serverRecipe, "The generated choices are no longer valid.");
                    return;
                }
                serverRecipe = selection.recipe();
            }
            be.recipePlayer=player;
            int taskID = override
                    ? be.beginRegeneration(serverRecipe, resultBeingRegenerated)
                    : be.beginGeneration(serverRecipe);
            if (taskID < 0) {
                sendRequestError(player, pos, serverRecipe, "The AI crafting table is busy.");
                return;
            }

            if (!override) com.watermelon0117.aicraft.abilities.ItemConcepts.remember(
                    resultID, com.watermelon0117.aicraft.abilities.ItemConcepts.get(selectedID));
            if(!vanilla.isEmpty()) {
                if(be.armGeneratedResult(taskID,vanilla,serverRecipe)) {
                    RecipeManager.get().addRecipe(vanilla,serverRecipe.items,false,be.mode(),player.getUUID());
                    menu.syncResultSlot(player);
                }
                return;
            }
            if (cached) {
                ItemStack stack = SpecialItemManager.get(level).getItem(resultID).copyWithCount(1);
                RecipeManager.get().addRecipe(stack, serverRecipe.items, RecipeManager.get().itemIsShapeless(stack),be.mode(),player.getUUID());
                if (be.armGeneratedResult(taskID, stack, serverRecipe)) {
                    menu.syncResultSlot(player);
                }
                return;
            }

            MinecraftServer server = player.getServer();
            if (server == null) {
                be.failGeneration(taskID);
                return;
            }

            ItemStackArray recipeSnapshot = ItemStackArray.deepCopy(serverRecipe);
            new ItemGenerator().generateForPlayer(resultID, selectedName, recipeSnapshot, player.getUUID(), be.mode())
                    .whenComplete((generatedItem, error) -> {
                      server.execute(() -> {
                        if (error != null) {
                            applyGeneratedFailure(level, player, pos, recipeSnapshot, taskID, error);
                            return;
                        }
                        try {
                            applyGeneratedResult(level, player, menu, pos, resultID, recipeSnapshot, taskID, generatedItem);
                        } catch (Throwable applyError) {
                            applyGeneratedFailure(level, player, pos, recipeSnapshot, taskID, applyError);
                        }
                      });
                    });
        }
    }

    @Override
    public Type<SSelectIdeaPacket> type() {
        return TYPE;
    }

    private static void applyGeneratedResult(ServerLevel level, ServerPlayer player, AICraftingTableMenu menu,
                                             BlockPos pos, String id, ItemStackArray recipe, int taskID,
                                             GeneratedItem generatedItem) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof AICraftingTableBlockEntity be)) {
            return;
        }
        if (!be.isGenerationActive(taskID, recipe)) {
            return;
        }

        ItemStack itemStack = generatedItem.itemStack().copyWithCount(1);
        byte[] processedTexture = TextureManager.applyTexture(generatedItem.rawTexture(), id);
        var surfaceTextures = new java.util.HashMap<String, byte[]>();
        for (var extra : generatedItem.extraTextures().entrySet())
            surfaceTextures.put(extra.getKey(), TextureManager.applySurfaceAtlas(extra.getValue(), extra.getKey()));
        SpecialItemManager.get(level).put(itemStack);
        ItemStack canonicalStack = SpecialItemManager.get(level).getItem(id).copyWithCount(1);
        RecipeManager.get().addRecipe(canonicalStack, recipe.items, generatedItem.shapeless(),be.mode(),player.getUUID());
        if (be.armGeneratedResult(taskID, canonicalStack, recipe)) {
            PacketHandler.sendToAllClients(new CAddTexturePacket(id, processedTexture));
            surfaceTextures.forEach((textureId, png) -> PacketHandler.sendToAllClients(new CAddTexturePacket(textureId, png)));
            if (player.containerMenu == menu && menu.blockEntity == be) {
                menu.syncResultSlot(player);
            }
        }
    }

    private static void applyGeneratedFailure(ServerLevel level, ServerPlayer player, BlockPos pos,
                                              ItemStackArray recipe, int taskID, Throwable error) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof AICraftingTableBlockEntity be
                && be.isGenerationActive(taskID, recipe) && be.failGeneration(taskID)) {
            sendRequestError(player, pos, recipe, unwrapMessage(error));
        }
    }

    private static String unwrapMessage(Throwable error) {
        while (error.getCause() != null && error.getCause() != error) error = error.getCause();
        if (error instanceof java.net.ConnectException) return "Сервер не смог подключиться к API.";
        String detail = error.getMessage();
        if (detail != null && detail.matches("(Text|Image) API HTTP [0-9]{3}")) return detail;
        System.err.println("AICRAFT_ITEM_GENERATION_FAILED type=" + error.getClass().getSimpleName());
        return "Не удалось создать предмет. Проверьте настройки и лимиты API на сервере.";
    }

    private static void sendRequestError(ServerPlayer player, BlockPos pos, ItemStackArray recipe, String message) {
        PacketHandler.sendToPlayer(new CGenIdeaPacket(
                pos, recipe.items, new ItemIdeas(), true, message), player);
    }
}
