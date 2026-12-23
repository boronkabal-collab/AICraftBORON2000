package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.common.RecipeManager;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class SPlaceRecipePacket implements CustomPacketPayload {
    public static final Type<SPlaceRecipePacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "place_recipe"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SPlaceRecipePacket> STREAM_CODEC =
            StreamCodec.ofMember(SPlaceRecipePacket::encode, SPlaceRecipePacket::new);

    private final BlockPos pos;
    private final ItemStack[] recipe;
    private final boolean shift;

    public SPlaceRecipePacket(BlockPos pos, ItemStack[] recipe, boolean shift) {
        this.pos = pos;
        this.recipe = recipe;
        this.shift = shift;
    }

    private SPlaceRecipePacket(RegistryFriendlyByteBuf buf) {
        ItemStack[] recipe = new ItemStack[9];
        this.pos = buf.readBlockPos();
        for (int i = 0; i < 9; i++) {
            recipe[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        this.recipe = recipe;
        this.shift = buf.readBoolean();
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        for (int i = 0; i < 9; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe[i]);
        }
        buf.writeBoolean(shift);
    }

    public void handle(IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && !player.level().isClientSide) {
            if (!(player.containerMenu instanceof AICraftingTableMenu menu) || !menu.isFor(pos)
                    || !RecipeManager.get().isKnownRecipe(recipe,menu.blockEntity.mode(),player.getUUID())) {
                return;
            }
            placeRecipe(menu, player);
            player.level().sendBlockUpdated(pos, player.level().getBlockState(pos), player.level().getBlockState(pos), Block.UPDATE_ALL);
        }
    }

    private void placeRecipe(AICraftingTableMenu menu, ServerPlayer player) {
        if (player.isCreative() && shift) {
            if(!RecipePlacer.alreadyHas(player, recipe))
                for (int i = 0; i < 9; i++)
                    menu.slots.get(i+1).set(ItemStack.EMPTY);
            RecipePlacer.forcePlaceRecipePattern(player, recipe);
        } else if (menu.canCraftRecipe(recipe)) {
            if(RecipePlacer.alreadyHas(player, recipe)){
                RecipePlacer.placeRecipePattern(player, recipe);
            } else if (RecipePlacer.clearGridToInventory(player, menu)) {
                RecipePlacer.placeRecipePattern(player, recipe);
            }
        } else {
            if (RecipePlacer.clearGridToInventory(player, menu)) {
                PacketHandler.sendToPlayer(new CPlaceGhostRecipePacket(pos, recipe), player);
            }
        }
        menu.broadcastChanges();
    }

    @Override
    public Type<SPlaceRecipePacket> type() {
        return TYPE;
    }
}
