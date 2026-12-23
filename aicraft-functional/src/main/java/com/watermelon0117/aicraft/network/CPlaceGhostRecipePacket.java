package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.client.screen.AICraftingTableScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class CPlaceGhostRecipePacket implements CustomPacketPayload {
    public static final Type<CPlaceGhostRecipePacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "place_ghost_recipe"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CPlaceGhostRecipePacket> STREAM_CODEC =
            StreamCodec.ofMember(CPlaceGhostRecipePacket::encode, CPlaceGhostRecipePacket::new);

    private final BlockPos pos;
    private final ItemStack[] recipe;

    public CPlaceGhostRecipePacket(BlockPos pos, ItemStack[] recipe) {
        this.pos = pos;
        this.recipe = recipe;
    }

    private CPlaceGhostRecipePacket(RegistryFriendlyByteBuf buf) {
        ItemStack[] recipe = new ItemStack[9];
        this.pos = buf.readBlockPos();
        for (int i = 0; i < 9; i++) {
            recipe[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        this.recipe = recipe;
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        for (int i = 0; i < 9; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe[i]);
        }
    }

    public void handle(IPayloadContext context) {
        if (Minecraft.getInstance().screen instanceof AICraftingTableScreen screen) {
            screen.recipeBookComponent.setupGhostRecipe(recipe);
        }
    }

    @Override
    public Type<CPlaceGhostRecipePacket> type() {
        return TYPE;
    }
}
