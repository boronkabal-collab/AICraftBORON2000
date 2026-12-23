package com.watermelon0117.aicraft.menu;

import com.watermelon0117.aicraft.init.BlockInit;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.common.RateLimitManager;
import com.watermelon0117.aicraft.common.RecipeManager;
import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.init.MenuInit;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.ItemStackHandler;

import java.util.*;

public class AICraftingTableMenu extends AbstractContainerMenu {
    public static final int RESULT_SLOT = 0;
    public static final int CRAFT_SLOT_START = 1;
    public static final int CRAFT_SLOT_END = 10;
    public static final int INV_SLOT_START = 10;
    public static final int INV_SLOT_END = 37;
    public static final int USE_ROW_SLOT_START = 37;
    public static final int USE_ROW_SLOT_END = 46;
    private final ContainerLevelAccess access;
    private final Player player;
    public final AICraftingTableBlockEntity blockEntity;
    public boolean hasCraftResult;
    private final int[] engineeringActivity=new int[4];
    private int activityTicks;
    public int engineeringActivity(int field){return engineeringActivity[field];}
    @Override public void broadcastChanges() {
        if(!player.level().isClientSide&&blockEntity.mode().equals("engineering")&&activityTicks++%20==0) {
            var status=com.watermelon0117.aicraft.common.EngineeringQueue.read(((ServerPlayer)player).getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize().resolve("aicraft/engineering"),player.getUUID());
            engineeringActivity[0]=status.queued();engineeringActivity[1]=status.running();engineeringActivity[2]=status.awaiting();engineeringActivity[3]=status.agent();
        }
        super.broadcastChanges();
    }
    public ItemStackArray currentRecipe;
    private int ideaRequestID;
    private int activeIdeaRequestID = -1;
    private ItemStackArray pendingIdeaRecipe;
    private ItemIdeas pendingIdeas;
    //Client Constructor
    public AICraftingTableMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf){
        this(id, inventory, inventory.player.level().getBlockEntity(buf.readBlockPos()));
    }
    //Server Constructor
    public AICraftingTableMenu(int id, Inventory inventory, BlockEntity blockEntity) {
        super(MenuInit.MAIN_MENU.get(), id);
        if (blockEntity instanceof AICraftingTableBlockEntity be) {
            this.blockEntity = be;
        } else {
            throw new IllegalStateException("AICraftingTableMenu be");
        }

        this.access = ContainerLevelAccess.create(be.getLevel(), be.getBlockPos());
        this.player = inventory.player;
        if(!inventory.player.level().isClientSide)be.recipePlayer=inventory.player;
        for(int i=0;i<4;i++){final int index=i;addDataSlot(new DataSlot(){public int get(){return engineeringActivity[index];}public void set(int value){engineeringActivity[index]=value;}});}

        ItemStackHandler itemStackHandler = be.getInventory();
        if(be.singleInput()&&!player.level().isClientSide){
            for(int slot=2;slot<10;slot++){
                ItemStack old=itemStackHandler.getStackInSlot(slot).copy();
                if(!old.isEmpty()){itemStackHandler.setStackInSlot(slot,ItemStack.EMPTY);inventory.placeItemBackInInventory(old);}
            }
        }
        this.addSlot(new ResultSlotItemHandler(this, player, itemStackHandler, 0, 132, 35));
        for (int i = 0; i < 3; ++i) {
            for (int j = 0; j < 3; ++j) {
                int index=j+i*3+1;
                boolean visible=!be.singleInput()||index==1;
                this.addSlot(new CraftingSlotItemHandler(this,itemStackHandler,index,
                    visible?(be.singleInput()?27:9+j*18):-10000,be.singleInput()?35:17+i*18){
                    @Override public boolean isActive(){return visible;}
                    @Override public boolean mayPlace(ItemStack stack){return visible&&super.mayPlace(stack);}
                    @Override public boolean mayPickup(Player player){return visible&&super.mayPickup(player);}
                });
            }
        }


        for (int k = 0; k < 3; ++k) {
            for (int i1 = 0; i1 < 9; ++i1) {
                this.addSlot(new Slot(inventory, i1 + k * 9 + 9, 8 + i1 * 18, 84 + k * 18));
            }
        }

        for (int l = 0; l < 9; ++l) {
            this.addSlot(new Slot(inventory, l, 8 + l * 18, 142));
        }
        if (!inventory.player.level().isClientSide && !be.isGeneratedResultReady()
                && !be.getInventory().getStackInSlot(0).isEmpty()) {
            be.cancelOperation();
        }
        this.hasCraftResult = be.isGeneratedResultReady();
        currentRecipe=new ItemStackArray(this);
    }

    private ItemStack delegateQuickMoveStack(Player player, int slotId){
        ItemStack itemstack = ItemStack.EMPTY;
        if (slotId < 0 || slotId >= this.slots.size()
                || slotId == RESULT_SLOT && !blockEntity.isGeneratedResultReady()) {
            return ItemStack.EMPTY;
        }
        Slot slot = this.slots.get(slotId);
        if (slotId == RESULT_SLOT && !slot.mayPickup(player)) {
            isCraftLimitReached(player, true);
            return ItemStack.EMPTY;
        }
        if (slot.hasItem()) {
            ItemStack itemstack1 = slot.getItem();
            itemstack = itemstack1.copy();
            if (slotId == 0) {  //shift take result
                this.access.execute((p_39378_, p_39379_) -> {
                    itemstack1.getItem().onCraftedBy(itemstack1, p_39378_, player);
                });
                if (!this.moveItemStackTo(itemstack1, 10, 46, true)) {
                    return ItemStack.EMPTY;
                }
                slot.onQuickCraft(itemstack1, itemstack);
            } else if (slotId >= 10 && slotId < 46) {  //if click in inventory and hot bar
                if (!this.moveItemStackTo(itemstack1, 1, 10, false)) {
                    if (slotId < 37) {  //swap between inventory and hot bar
                        if (!this.moveItemStackTo(itemstack1, 37, 46, false)) {
                            return ItemStack.EMPTY;
                        }
                    } else if (!this.moveItemStackTo(itemstack1, 10, 37, false)) {
                        return ItemStack.EMPTY;
                    }
                }
            } else if (!this.moveItemStackTo(itemstack1, 10, 46, false)) {
                //click in material, if inv full return
                return ItemStack.EMPTY;
            }

            if (itemstack1.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }

            if (itemstack1.getCount() == itemstack.getCount()) {
                return ItemStack.EMPTY;
            }

            slot.onTake(player, slotId==0?itemstack.copyWithCount(itemstack.getCount()-itemstack1.getCount()):itemstack);

        }
        //System.out.println("return"+itemstack.getDisplayName());
        return itemstack;
    }
    public ItemStack quickMoveStack(Player player, int slotId) {
        return delegateQuickMoveStack(player,slotId);
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (slotId == RESULT_SLOT && clickType == ClickType.CLONE) {
            return;
        }
        if (slotId == RESULT_SLOT && isCraftLimitReached(player, true)) {
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    private boolean isCraftLimitReached(Player player, boolean notifyPlayer) {
        if (!(player instanceof ServerPlayer serverPlayer)
                || !MainItem.isMainItem(getSlot(RESULT_SLOT).getItem())) {
            return false;
        }
        var result = RateLimitManager.checkCraft(serverPlayer);
        if (result.allowed()) {
            return false;
        }
        if (notifyPlayer) {
            RateLimitManager.sendCraftLimitMessage(serverPlayer, result);
        }
        return true;
    }

    @Override
    public boolean stillValid(Player p_38874_) {
        return stillValid(access, p_38874_, blockEntity.getBlockState().getBlock());
    }

    public void slotsChanged() {
        this.access.execute((level, pos) -> {
            ItemStackArray updatedRecipe = new ItemStackArray(this);
            if (!currentRecipe.equals(updatedRecipe)) {
                invalidateIdeaRequest();
                if (!level.isClientSide) {
                    if (blockEntity.getProgress() != 0 || !blockEntity.getInventory().getStackInSlot(0).isEmpty()) {
                        blockEntity.cancelOperation();
                    }
                    blockEntity.recipePlayer=this.player;
                    blockEntity.restoreKnownRecipe();
                    syncResultSlot((ServerPlayer) this.player);
                }
                currentRecipe = updatedRecipe;
            }
        });
    }

    public boolean isFor(BlockPos pos) {
        return blockEntity.getBlockPos().equals(pos)
                && player.level().getBlockEntity(pos) == blockEntity
                && stillValid(player);
    }

    public ItemStackArray copyInputGrid() {
        return blockEntity.copyInputGrid();
    }

    public boolean submittedRecipeMatches(ItemStack[] submittedRecipe) {
        return submittedRecipe != null && submittedRecipe.length == 9
                && copyInputGrid().equals(new ItemStackArray(submittedRecipe));
    }

    public boolean isIdeaRequestPending() {
        return activeIdeaRequestID != -1;
    }

    public int beginIdeaRequest(ItemStackArray recipe) {
        if (player.level().isClientSide || player.containerMenu != this || recipe == null || recipe.isEmpty()
                || !blockEntity.inputGridMatches(recipe) || blockEntity.getProgress() != 0
                || !blockEntity.getInventory().getStackInSlot(0).isEmpty() || activeIdeaRequestID != -1) {
            return -1;
        }
        ideaRequestID++;
        activeIdeaRequestID = ideaRequestID;
        pendingIdeaRecipe = ItemStackArray.deepCopy(recipe);
        pendingIdeas = null;
        blockEntity.suspendRecipeRecall();
        return ideaRequestID;
    }

    public boolean isIdeaRequestCurrent(int requestID, ItemStackArray recipe) {
        return requestID == ideaRequestID && requestID == activeIdeaRequestID && player.containerMenu == this
                && pendingIdeaRecipe != null && pendingIdeaRecipe.equals(recipe)
                && blockEntity.inputGridMatches(recipe) && blockEntity.getProgress() == 0
                && blockEntity.getInventory().getStackInSlot(0).isEmpty();
    }

    public boolean completeIdeaRequest(int requestID, ItemStackArray recipe, ItemIdeas ideas) {
        boolean current = isIdeaRequestCurrent(requestID, recipe);
        if (requestID == activeIdeaRequestID) {
            activeIdeaRequestID = -1;
        }
        if (!current || ideas == null) {
            return false;
        }
        pendingIdeas = ideas;
        return true;
    }

    public boolean failIdeaRequest(int requestID, ItemStackArray recipe) {
        boolean current = isIdeaRequestCurrent(requestID, recipe);
        if (requestID == activeIdeaRequestID) {
            activeIdeaRequestID = -1;
        }
        if (current) {
            invalidateIdeaRequest();
        }
        return current;
    }

    public IdeaSelection consumePendingIdea(String requestedID, String requestedName) {
        ItemStackArray actualRecipe = copyInputGrid();
        if (pendingIdeas == null || pendingIdeaRecipe == null || !pendingIdeaRecipe.equals(actualRecipe)
                || blockEntity.getProgress() != 0 || !blockEntity.getInventory().getStackInSlot(0).isEmpty()) {
            return null;
        }
        for (int i = 0; i < 3; i++) {
            if (Objects.equals(pendingIdeas.id[i], requestedID) && Objects.equals(pendingIdeas.names[i], requestedName)) {
                IdeaSelection selection = new IdeaSelection(
                        pendingIdeas.id[i], pendingIdeas.names[i], ItemStackArray.deepCopy(pendingIdeaRecipe));
                invalidateIdeaRequest();
                return selection;
            }
        }
        return null;
    }

    public void invalidateIdeaRequest() {
        ideaRequestID++;
        pendingIdeaRecipe = null;
        pendingIdeas = null;
        blockEntity.resumeRecipeRecall();
    }
    @Override public void removed(Player player) {
        super.removed(player);
        invalidateIdeaRequest();
    }

    public boolean canTakeGeneratedResult(Player player) {
        if(!player.level().isClientSide&&blockEntity.resultOwner!=null&&!blockEntity.resultOwner.equals(player.getUUID()))return false;
        return !player.isSpectator() && stillValid(player) && blockEntity.isGeneratedResultReady();
    }

    public void syncResultSlot(ServerPlayer serverPlayer) {
        ItemStack result = blockEntity.getInventory().getStackInSlot(0).copy();
        setRemoteSlot(RESULT_SLOT, result);
        serverPlayer.connection.send(new ClientboundContainerSetSlotPacket(
                containerId, incrementStateId(), RESULT_SLOT, result));
    }

    public record IdeaSelection(String id, String name, ItemStackArray recipe) {}
    public boolean canCraft(ItemStack itemStack) {
        List<ItemStack[]> recipes = RecipeManager.get().getRecipesForItem(itemStack,blockEntity.mode(),player.getUUID());
        for (var recipe : recipes)
            if (canCraftRecipe(recipe))
                return true;
        return false;
    }
    public boolean canCraftRecipe(ItemStack[] recipe) {
        if (recipe == null || recipe.length != 9)
            throw new IllegalArgumentException("recipe must contain exactly 9 entries");
        /* 1 ── Copy every non-empty recipe slot into a “still-needed” list. */
        List<ItemStack> need = new ArrayList<>();
        for (ItemStack s : recipe) {
            if (s != null && !s.isEmpty()) need.add(s.copy());   // we’ll shrink() later
        }
        /* 2 ── Walk container slots 1-46, paying down those needs. */
        for (int slot = 1; slot < this.slots.size() && !need.isEmpty(); ++slot) {
            ItemStack inv = this.getSlot(slot).getItem();
            if (inv.isEmpty()) continue;
            int invLeft = inv.getCount();
            // Consume this inventory stack against *all* matching needs
            for (Iterator<ItemStack> it = need.iterator(); it.hasNext() && invLeft > 0; ) {
                ItemStack req = it.next();
                if (!ItemStack.isSameItemSameComponents(inv, req)) continue;

                int take = Math.min(invLeft, req.getCount());
                invLeft -= take;
                req.shrink(take);                                // pay down this need
                if (req.isEmpty()) it.remove();                  // fully satisfied
            }
        }
        return need.isEmpty();                                   // true ⇒ everything found
    }
}
