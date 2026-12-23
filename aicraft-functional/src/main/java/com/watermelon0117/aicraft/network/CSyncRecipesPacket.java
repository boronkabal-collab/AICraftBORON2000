package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.common.RecipeManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

public class CSyncRecipesPacket implements CustomPacketPayload {
    public static final Type<CSyncRecipesPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "sync_recipes"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CSyncRecipesPacket> STREAM_CODEC =
            StreamCodec.ofMember(CSyncRecipesPacket::encode, CSyncRecipesPacket::new);

    private final List<RecipeManager.Recipe> payload;

    // Constructor for sending
    public CSyncRecipesPacket(List<RecipeManager.Recipe> payload){
        this.payload = payload;
    }

    // Constructor for receiving (decode)
    private CSyncRecipesPacket(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        this.payload = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            RecipeManager.Recipe recipe = fromNetwork(buf);
            this.payload.add(recipe);
        }
    }

    // Encode for sending
    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(payload.size());
        for (RecipeManager.Recipe recipe : payload) {
            toNetwork(buf, recipe);
        }
    }

    // Handle on client side
    public void handle(IPayloadContext context) {
        RecipeManager.ClientSide.refill(payload);
    }

    public static RecipeManager.Recipe fromNetwork(RegistryFriendlyByteBuf buf) {
        boolean shapeless = buf.readBoolean();
        String mode=buf.readUtf(32);
        ItemStack result = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        ItemStack[] grid = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            grid[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        return new RecipeManager.Recipe(result, grid, shapeless,mode);
    }

    public static void toNetwork(RegistryFriendlyByteBuf buf, RecipeManager.Recipe recipe) {
        buf.writeBoolean(recipe.shapeless);buf.writeUtf(recipe.mode,32);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe.result);
        for (int i = 0; i < 9; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe.grid[i]);
        }
    }

    @Override
    public Type<CSyncRecipesPacket> type() {
        return TYPE;
    }
}
