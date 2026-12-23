package com.watermelon0117.aicraft.network;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
/** Small bounded frames; artifacts are streamed in chunks rather than oversized payloads. */
public record DynamicWirePacket(String kind,String payload) implements CustomPacketPayload {
 public DynamicWirePacket {if(kind.length()>24||payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>28000)throw new IllegalArgumentException("Dynamic frame too large");}
 public static final Type<DynamicWirePacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("aicraft","dynamic_wire"));
 public static final StreamCodec<RegistryFriendlyByteBuf,DynamicWirePacket> STREAM_CODEC=StreamCodec.ofMember(DynamicWirePacket::encode,DynamicWirePacket::decode);
 private static DynamicWirePacket decode(RegistryFriendlyByteBuf b){return new DynamicWirePacket(b.readUtf(24),b.readUtf(28000));}
 private void encode(RegistryFriendlyByteBuf b){b.writeUtf(kind,24);b.writeUtf(payload,28000);}
 public Type<DynamicWirePacket> type(){return TYPE;}
 public void handle(IPayloadContext context){
  if(kind.equals("token_usage")){
   if(context.flow()==net.minecraft.network.protocol.PacketFlow.CLIENTBOUND)
    com.watermelon0117.aicraft.client.TokenUsageHud.receive(context,payload);
   return;
  }
  if(context.player() instanceof ServerPlayer player){
   if(kind.equals("inspect_request")){com.watermelon0117.aicraft.common.EngineeringRequestInspection.receive(player,payload);}
   else if(kind.equals("owner_frame")){try{com.watermelon0117.aicraft.dynamic.OwnerVisualFrames.receive(player,com.google.gson.JsonParser.parseString(payload).getAsJsonObject());}catch(Exception e){System.err.println("OWNER_FRAME_REJECTED "+e.getClass().getSimpleName());}}
   else com.watermelon0117.aicraft.dynamic.RemoteModules.receive(player,kind,payload);
  }
  else com.watermelon0117.aicraft.dynamic.client.RemoteClientModules.receive(context,kind,payload);
 }
}
