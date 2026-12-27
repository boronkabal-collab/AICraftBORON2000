package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.common.SpecialItemManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;

public class CSyncSpecialItemsPacket implements CustomPacketPayload {
    public static final Type<CSyncSpecialItemsPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "sync_special_items"));
    private static final StreamCodec<RegistryFriendlyByteBuf, Map<String, ItemStack>> PAYLOAD_CODEC =
            ByteBufCodecs.map(HashMap::new, ByteBufCodecs.STRING_UTF8, ItemStack.OPTIONAL_STREAM_CODEC);
    public static final StreamCodec<RegistryFriendlyByteBuf, CSyncSpecialItemsPacket> STREAM_CODEC =
            StreamCodec.composite(PAYLOAD_CODEC, packet -> packet.payload, CSyncSpecialItemsPacket::new);

    private final Map<String, ItemStack> payload;

    public CSyncSpecialItemsPacket(Map<String, ItemStack> payload){
        this.payload=payload;
    }

    public static CSyncSpecialItemsPacket forCatalog(Map<String,ItemStack> canonical) {
        return new CSyncSpecialItemsPacket(com.watermelon0117.aicraft.common.CatalogDescriptions.snapshot(canonical));
    }

    public void handle(IPayloadContext context) {
        ClientHandler.handle(payload);
    }

    @Override
    public Type<CSyncSpecialItemsPacket> type() {
        return TYPE;
    }

    /**
     * Kept in a separate class so loading and registering the payload on a
     * dedicated server does not resolve client-only Minecraft classes.
     */
    @OnlyIn(Dist.CLIENT)
    private static final class ClientHandler {
        private ClientHandler() {}

        private static void handle(Map<String, ItemStack> payload) {
            SpecialItemManager.ClientSide.refill(payload);
            com.watermelon0117.aicraft.client.ClientCreativeTabRefresher.refresh();
        }
    }
}
