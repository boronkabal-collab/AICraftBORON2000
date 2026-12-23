package com.watermelon0117.aicraft.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class PacketHandler {
    private static final String PROTOCOL_VERSION = "3";

    private PacketHandler() {}

    public static void register(RegisterPayloadHandlersEvent event){
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION)
                .optional()
                .executesOn(HandlerThread.MAIN);

        registrar.playToServer(SSelectIdeaPacket.TYPE, SSelectIdeaPacket.STREAM_CODEC, SSelectIdeaPacket::handle)
                .playBidirectional(DynamicWirePacket.TYPE, DynamicWirePacket.STREAM_CODEC, DynamicWirePacket::handle)
                .playBidirectional(ProviderAdmin.TYPE, ProviderAdmin.STREAM_CODEC, ProviderAdmin::handle)
                .playToServer(SEngineeringRequestPacket.TYPE, SEngineeringRequestPacket.STREAM_CODEC, SEngineeringRequestPacket::handle)
                .playToServer(SGenIdeaPacket.TYPE, SGenIdeaPacket.STREAM_CODEC, SGenIdeaPacket::handle)
                .playToClient(CGenIdeaPacket.TYPE, CGenIdeaPacket.STREAM_CODEC, CGenIdeaPacket::handle)
                .playToServer(SPlaceRecipePacket.TYPE, SPlaceRecipePacket.STREAM_CODEC, SPlaceRecipePacket::handle)
                .playToClient(CPlaceGhostRecipePacket.TYPE, CPlaceGhostRecipePacket.STREAM_CODEC, CPlaceGhostRecipePacket::handle)
                .playToClient(CSyncSpecialItemsPacket.TYPE, CSyncSpecialItemsPacket.STREAM_CODEC, CSyncSpecialItemsPacket::handle)
                .playToClient(CSendAllTexturePacket.TYPE, CSendAllTexturePacket.STREAM_CODEC, CSendAllTexturePacket::handle)
                .playToClient(CAddTexturePacket.TYPE, CAddTexturePacket.STREAM_CODEC, CAddTexturePacket::handle)
                .playToClient(CSyncRecipesPacket.TYPE, CSyncRecipesPacket.STREAM_CODEC, CSyncRecipesPacket::handle);
    }

    public static void sendToServer(CustomPacketPayload msg){
        PacketDistributor.sendToServer(msg);
    }

    public static void sendToPlayer(CustomPacketPayload msg, ServerPlayer player){
        PacketDistributor.sendToPlayer(player, msg);
    }

    public static void sendToAllClients(CustomPacketPayload msg){
        PacketDistributor.sendToAllPlayers(msg);
    }
}
