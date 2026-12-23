package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;

public class CSendAllTexturePacket implements CustomPacketPayload {
    public static final Type<CSendAllTexturePacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "send_all_textures"));
    private static final StreamCodec<RegistryFriendlyByteBuf, Map<String, byte[]>> PAYLOAD_CODEC =
            ByteBufCodecs.map(
                    size -> new HashMap<>(size),
                    ByteBufCodecs.STRING_UTF8,
                    ByteBufCodecs.BYTE_ARRAY);
    public static final StreamCodec<RegistryFriendlyByteBuf, CSendAllTexturePacket> STREAM_CODEC =
            StreamCodec.composite(PAYLOAD_CODEC, packet -> packet.payload, CSendAllTexturePacket::new);

    private final Map<String, byte[]> payload;

    public CSendAllTexturePacket(Map<String, byte[]> payload){
        this.payload=payload;
    }

    public void handle(IPayloadContext context) {
        MainItem.renderer.loadFromPacket(context.listener(), payload);
    }

    @Override
    public Type<CSendAllTexturePacket> type() {
        return TYPE;
    }
}
