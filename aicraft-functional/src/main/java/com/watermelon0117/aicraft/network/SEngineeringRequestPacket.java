package com.watermelon0117.aicraft.network;
import com.watermelon0117.aicraft.common.EngineeringRequests;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;
public record SEngineeringRequestPacket(BlockPos pos,String description) implements CustomPacketPayload {
 public static final Type<SEngineeringRequestPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("aicraft","engineering_request"));
 public static final StreamCodec<RegistryFriendlyByteBuf,SEngineeringRequestPacket> STREAM_CODEC=StreamCodec.ofMember(SEngineeringRequestPacket::encode,SEngineeringRequestPacket::decode);
 private static SEngineeringRequestPacket decode(RegistryFriendlyByteBuf buf){return new SEngineeringRequestPacket(buf.readBlockPos(),buf.readUtf(EngineeringRequests.MAX_PREFERENCE_LENGTH));}
 private void encode(RegistryFriendlyByteBuf buf){buf.writeBlockPos(pos);buf.writeUtf(description,EngineeringRequests.MAX_PREFERENCE_LENGTH);}
 public Type<SEngineeringRequestPacket> type(){return TYPE;}
 public void handle(IPayloadContext context) {
  if(!(context.player() instanceof ServerPlayer player)||!(player.containerMenu instanceof AICraftingTableMenu menu)
    ||!menu.isFor(pos)||!menu.stillValid(player)||!menu.blockEntity.mode().equals("engineering"))return;
  try {
   if(description.startsWith("@engineering-page:")){com.watermelon0117.aicraft.common.EngineeringTelemetry.page(player.getUUID(),Integer.parseInt(description.substring(18)));return;}
   if(description.startsWith("@engineering-stop:")){EngineeringRequests.stop(player,description.substring(18));return;}
   int selected=-1;String wish=description;
   if(description.startsWith("@engineering-slot:")){
    int end=description.indexOf('\n');if(end<0)throw new IllegalArgumentException("Некорректная заявка");
    selected=Integer.parseInt(description.substring(18,end));wish=description.substring(end+1);
   }
   var path=EngineeringRequests.submit(player,menu.blockEntity,wish,selected);
   player.sendSystemMessage(Component.literal("Запрос с пожеланиями сохранён для ИИ-агента: "+path.getFileName()+EngineeringRequests.queueSummary(player.getServer(),player.getUUID())));
  }catch(Exception error){player.sendSystemMessage(Component.literal("Инженерный стол: "+error.getMessage()));}
 }
}
