package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class CAddTexturePacket implements CustomPacketPayload {
    public static final Type<CAddTexturePacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "add_texture"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CAddTexturePacket> STREAM_CODEC =
            StreamCodec.ofMember(CAddTexturePacket::encode, CAddTexturePacket::new);

    private final String id;
    private final byte[] text;

    public CAddTexturePacket(String id, byte[] text){
        this.id=id;
        this.text=text;
    }

    private CAddTexturePacket(RegistryFriendlyByteBuf buf) {
        id=buf.readUtf();
        text=buf.readByteArray();
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(id);
        buf.writeByteArray(text);
    }

    public void handle(IPayloadContext context) {
        MainItem.renderer.addFromPacket(context.listener(), id, text);
    }

    @Override
    public Type<CAddTexturePacket> type() {
        return TYPE;
    }
}
