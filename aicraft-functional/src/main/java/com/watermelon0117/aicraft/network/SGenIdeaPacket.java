package com.watermelon0117.aicraft.network;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.common.GenerationAllowance;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.common.RateLimitManager;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.gpt.delegate.IdeaGenerator;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class SGenIdeaPacket implements CustomPacketPayload {
    private record RequestOwner(MinecraftServer server, UUID player) {}
    private static final Set<RequestOwner> ACTIVE_REQUESTS = ConcurrentHashMap.newKeySet();
    public static final Type<SGenIdeaPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "generate_idea"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SGenIdeaPacket> STREAM_CODEC =
            StreamCodec.ofMember(SGenIdeaPacket::encode, SGenIdeaPacket::new);

    private final BlockPos pos;
    private final ItemStack[] recipe;
    private final String lang;
    private final boolean newVariants;

    public SGenIdeaPacket(BlockPos pos, ItemStackArray recipe, String lang) {
        this(pos,recipe,lang,false);
    }
    public SGenIdeaPacket(BlockPos pos, ItemStackArray recipe, String lang, boolean newVariants) {
        this.pos = pos;
        this.recipe = ItemStackArray.deepCopy(recipe).items;
        this.lang = lang;
        this.newVariants = newVariants;
    }

    private SGenIdeaPacket(RegistryFriendlyByteBuf buf) {
        ItemStack[] recipe = new ItemStack[9];
        this.pos = buf.readBlockPos();
        for (int i = 0; i < 9; i++) {
            recipe[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        this.recipe = recipe;
        this.lang = buf.readUtf(32);
        this.newVariants = buf.readBoolean();
    }

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        for (int i = 0; i < 9; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, recipe[i]);
        }
        buf.writeUtf(lang, 32);
        buf.writeBoolean(newVariants);
    }

    public void handle(IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && !player.level().isClientSide) {
            if (!(player.containerMenu instanceof AICraftingTableMenu menu) || !menu.isFor(pos)
                    || !menu.submittedRecipeMatches(recipe)) {
                return;
            }

            ItemStackArray serverRecipe = menu.copyInputGrid();
            if(menu.blockEntity.mode().equals("engineering")) {
                try {
                    var request=com.watermelon0117.aicraft.common.EngineeringRequests.submit(player,menu.blockEntity);
                    player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Запрос для внешнего агента сохранён: "+request.getFileName()+com.watermelon0117.aicraft.common.EngineeringRequests.queueSummary(player.getServer(),player.getUUID())));
                }catch(Exception error){player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Инженерный стол: "+error.getMessage()));}
                return;
            }
            if(menu.blockEntity.mode().equals("deconstructor") && java.util.Arrays.stream(serverRecipe.items).filter(stack->!stack.isEmpty()).count()!=1) {
                sendRequestError(player,pos,serverRecipe,"Деконструктор разбирает один вид предмета: заполни только одну ячейку.");return;
            }
            if(menu.blockEntity.mode().equals("alchemy") && com.watermelon0117.aicraft.common.SavedCraftingRecipe.existing(
                net.minecraft.world.item.crafting.CraftingInput.of(3,3,java.util.Arrays.asList(serverRecipe.items)),player.level()).isPresent()) {
                menu.blockEntity.resumeRecipeRecall();menu.blockEntity.restoreKnownRecipe();menu.syncResultSlot(player);return;
            }
            // A repeated click is not a failed generation. Keep the original
            // request and the client's waiting screen instead of sending an error packet.
            if (menu.isIdeaRequestPending()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "Подбор предметов ещё идёт. Дождись результата первого запроса."), true);
                return;
            }
            if (GenerationAllowance.exhausted(player)) {
                sendRequestError(player, pos, serverRecipe, GenerationAllowance.MESSAGE);
                return;
            }
            if (newVariants && menu.blockEntity.isGeneratedResultReady()) {
                menu.blockEntity.suspendRecipeRecall();
                menu.blockEntity.cancelOperation();
                menu.syncResultSlot(player);
            }
            int requestID = menu.beginIdeaRequest(serverRecipe);
            MinecraftServer server = player.getServer();
            if (requestID < 0) {
                sendRequestError(player, pos, serverRecipe, "Верстак сейчас недоступен: проверь рецепт и слот результата.");
                return;
            }
            if (server == null) {
                menu.failIdeaRequest(requestID, serverRecipe);
                return;
            }

            UUID playerID = player.getUUID();
            var owner = new RequestOwner(server,playerID);
            if (!ACTIVE_REQUESTS.add(owner)) {
                menu.failIdeaRequest(requestID, serverRecipe);
                sendRequestError(player, pos, serverRecipe, "Предыдущий запрос ещё выполняется. Дождись его завершения.");
                return;
            }

            var limitResult = RateLimitManager.tryConsumeIdea(player);
            if (!limitResult.allowed()) {
                ACTIVE_REQUESTS.remove(owner);
                menu.failIdeaRequest(requestID, serverRecipe);
                PacketHandler.sendToPlayer(CGenIdeaPacket.ideaRateLimit(
                        pos, serverRecipe.items, limitResult.retryAfterMillis()), player);
                return;
            }

            CompletableFuture<ItemIdeas> future;
            try {
                IdeaGenerator generator = new IdeaGenerator();
                future = generator.generateForPlayer(serverRecipe, lang, playerID, menu.blockEntity.mode());
            } catch (Throwable error) {
                ACTIVE_REQUESTS.remove(owner);
                if (menu.failIdeaRequest(requestID, serverRecipe)) {
                    sendRequestError(player, pos, serverRecipe, errorMessage(error));
                }
                return;
            }

            future.whenComplete((results, error) -> {
                ACTIVE_REQUESTS.remove(owner);
                server.execute(() -> {
                    if (error == null) {
                        if (menu.completeIdeaRequest(requestID, serverRecipe, results)) {
                            PacketHandler.sendToPlayer(
                                    new CGenIdeaPacket(pos, serverRecipe.items, results, false, ""), player);
                        }
                    } else {
                        if (menu.failIdeaRequest(requestID, serverRecipe)) {
                            sendRequestError(player, pos, serverRecipe, errorMessage(error));
                        }
                    }
                });
            });
        }
    }

    private static void sendRequestError(ServerPlayer player, BlockPos pos, ItemStackArray recipe, String message) {
        PacketHandler.sendToPlayer(new CGenIdeaPacket(
                pos, recipe.items, new ItemIdeas(), true, message), player);
    }

    private static String errorMessage(Throwable error) {
        while (error.getCause() != null && error.getCause() != error) error = error.getCause();
        if (error instanceof java.net.ConnectException) return "Сервер не смог подключиться к API.";
        String detail = error.getMessage();
        if (detail != null && detail.matches("(Text|Image) API HTTP [0-9]{3}")) return detail;
        System.err.println("AICRAFT_ITEM_GENERATION_FAILED type=" + error.getClass().getSimpleName());
        return "Не удалось создать предмет. Проверьте настройки и лимиты API на сервере.";
    }

    @Override
    public Type<SGenIdeaPacket> type() {
        return TYPE;
    }
}
