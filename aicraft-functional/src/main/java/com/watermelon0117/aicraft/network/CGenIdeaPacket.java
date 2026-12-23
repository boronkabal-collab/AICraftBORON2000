package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.client.screen.AICraftingTableScreen;
import com.watermelon0117.aicraft.common.RateLimitManager;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class CGenIdeaPacket implements CustomPacketPayload {
    private static final int ERROR_GENERIC = 0;
    private static final int ERROR_IDEA_LIMIT = 1;
    private static final int ERROR_CRAFT_LIMIT = 2;
    public static final Type<CGenIdeaPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "generate_idea_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CGenIdeaPacket> STREAM_CODEC =
            StreamCodec.ofMember(CGenIdeaPacket::encode, CGenIdeaPacket::new);

    private final BlockPos pos;
    private final ItemStack[] recipe;
    private final ItemIdeas ideas;
    private final boolean err;
    private final String errMsg;
    private final int errorType;
    private final long retryAfterMillis;

    public CGenIdeaPacket(BlockPos pos, ItemStack[] recipe, ItemIdeas ideas, boolean err, String errMsg) {
        this(pos, recipe, ideas, err, errMsg, ERROR_GENERIC, 0L);
    }

    private CGenIdeaPacket(BlockPos pos, ItemStack[] recipe, ItemIdeas ideas, boolean err, String errMsg,
                           int errorType, long retryAfterMillis) {
        this.pos = pos;
        this.recipe = recipe;
        this.ideas = ideas;
        this.err = err;
        this.errMsg = errMsg;
        this.errorType = errorType;
        this.retryAfterMillis = Math.max(0L, retryAfterMillis);
    }

    public static CGenIdeaPacket ideaRateLimit(BlockPos pos, ItemStack[] recipe, long retryAfterMillis) {
        return new CGenIdeaPacket(
                pos, recipe, new ItemIdeas(), true, "", ERROR_IDEA_LIMIT, retryAfterMillis);
    }

    public static CGenIdeaPacket craftRateLimit(BlockPos pos, ItemStack[] recipe, long retryAfterMillis) {
        return new CGenIdeaPacket(
                pos, recipe, new ItemIdeas(), true, "", ERROR_CRAFT_LIMIT, retryAfterMillis);
    }

    private CGenIdeaPacket(RegistryFriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        ItemStack[] recipe = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            recipe[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        this.recipe = recipe;
        this.ideas = new ItemIdeas(buf);
        this.err = buf.readBoolean();
        this.errMsg = buf.readUtf();
        int decodedErrorType = buf.readUnsignedByte();
        this.errorType = decodedErrorType >= ERROR_GENERIC && decodedErrorType <= ERROR_CRAFT_LIMIT
                ? decodedErrorType
                : ERROR_GENERIC;
        this.retryAfterMillis = Math.max(0L, buf.readVarLong());
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        for (int i = 0; i < 9; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe[i]);
        }
        ideas.write(buf);
        buf.writeBoolean(err);
        buf.writeUtf(errMsg);
        buf.writeByte(errorType);
        buf.writeVarLong(retryAfterMillis);
    }

    public void handle(IPayloadContext context) {
        Component errorMessage = err ? createErrorMessage() : Component.empty();
        if (Minecraft.getInstance().screen instanceof AICraftingTableScreen screen
                && screen.getMenu().blockEntity.getBlockPos().equals(pos)) {
            screen.handleIdeaPacket(
                    recipe, ideas, err, errorMessage, errorType == ERROR_CRAFT_LIMIT);
        } else if (err && context.player() != null) {
            context.player().sendSystemMessage(errorMessage);
        }
    }

    private Component createErrorMessage() {
        if (errorType == ERROR_IDEA_LIMIT) {
            return RateLimitManager.ideaLimitMessage(retryAfterMillis);
        }
        if (errorType == ERROR_CRAFT_LIMIT) {
            return RateLimitManager.craftLimitMessage(retryAfterMillis);
        }

        var message = Component.translatable(
                "message.aicraft.ai_crafting_table.error").withStyle(ChatFormatting.RED);
        if (!errMsg.isBlank()) {
            message.append(Component.literal(" " + errMsg).withStyle(ChatFormatting.RED));
        }
        return message;
    }

    @Override
    public Type<CGenIdeaPacket> type() {
        return TYPE;
    }
}
