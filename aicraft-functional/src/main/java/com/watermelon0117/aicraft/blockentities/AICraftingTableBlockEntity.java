package com.watermelon0117.aicraft.blockentities;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.init.BlockEntityInit;
import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.RangedWrapper;
import org.jetbrains.annotations.Nullable;

public class AICraftingTableBlockEntity extends BlockEntity implements MenuProvider {
    public static final int RESULT_READY_PROGRESS = 580;
    private static final String RESULT_OWNER = "ResultOwner";
    private int progress=0;
    private boolean consumingResult;
    private boolean vanillaResult,paidVanillaResult;
    private int taskID=0;
    private ItemStackArray readyRecipe;
    private ItemStack authorizedResult = ItemStack.EMPTY;
    public boolean singleInput(){return !mode().equals("alchemy");}
    private final ItemStackHandler inventory = new ItemStackHandler(10) {
        @Override public boolean isItemValid(int slot,ItemStack stack){return (!singleInput()||slot<=1)&&super.isItemValid(slot,stack);}
        @Override
        protected void onContentsChanged(int slot) {
            super.onContentsChanged(slot);
            AICraftingTableBlockEntity.this.setChanged();
            if (!consumingResult && slot > 0 && level != null && !level.isClientSide
                    && (progress != 0 || !getStackInSlot(0).isEmpty())) {
                if(paidVanillaResult){readyRecipe=copyInputGrid();setChanged();sync();}
                else AICraftingTableBlockEntity.this.cancelOperation();
            }
        }
    };
    private final IItemHandler automationInventory = new RangedWrapper(inventory, 1, 10);
    public AICraftingTableBlockEntity(BlockPos p_155229_, BlockState p_155230_) {
        super(BlockEntityInit.AI_CRAFTING_TABLE_BE.get(), p_155229_, p_155230_);
    }
    @Override
    protected void loadAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
        super.loadAdditional(nbt, registries);
        var tag = nbt.getCompound(AICraftingTable.MODID);
        this.inventory.deserializeNBT(registries, tag.getCompound("Inventory"));
        this.progress=tag.getInt("Progress");
        vanillaResult=tag.getBoolean("VanillaResult");paidVanillaResult=tag.getBoolean("PaidVanillaResult");
        ItemStack loadedResult = this.inventory.getStackInSlot(0);
        ItemStackArray loadedRecipe = copyInputGrid();
        if (level != null && level.isClientSide) {
            boolean loadedVanilla=vanillaResult,loadedPaid=paidVanillaResult;clearResultAuthorization();vanillaResult=loadedVanilla;paidVanillaResult=loadedPaid;
            if (this.progress == RESULT_READY_PROGRESS && !loadedResult.isEmpty() && (!loadedRecipe.isEmpty()||paidVanillaResult)) {
                this.authorizedResult = loadedResult.copy();
                this.readyRecipe = loadedRecipe;
            } else if (this.progress == RESULT_READY_PROGRESS) {
                this.inventory.setStackInSlot(0, ItemStack.EMPTY);
                this.progress = 0;
            }
            return;
        }
        if (this.progress != RESULT_READY_PROGRESS || loadedResult.isEmpty() || (loadedRecipe.isEmpty()&&!paidVanillaResult)) {
            this.inventory.setStackInSlot(0, ItemStack.EMPTY);
            this.progress = 0;
            clearResultAuthorization();
        } else {
            this.authorizedResult = loadedResult.copy();
            this.readyRecipe = loadedRecipe;
            // Legacy saves never recorded an owner. Opening the menu must not claim their result.
            this.resultOwner = tag.hasUUID(RESULT_OWNER) ? tag.getUUID(RESULT_OWNER) : null;
        }
    }
    @Override
    protected void saveAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
        super.saveAdditional(nbt, registries);
        var tag=new CompoundTag();
        tag.put("Inventory", this.inventory.serializeNBT(registries));
        tag.putInt("Progress", this.progress);
        tag.putBoolean("VanillaResult",vanillaResult);tag.putBoolean("PaidVanillaResult",paidVanillaResult);
        if (resultOwner != null && progress == RESULT_READY_PROGRESS && !inventory.getStackInSlot(0).isEmpty()) {
            tag.putUUID(RESULT_OWNER, resultOwner);
        }
        nbt.put(AICraftingTable.MODID, tag);
    }
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag= new CompoundTag();
        saveAdditional(tag, registries);
        // Ownership is enforced on the server. Keep it out of chunk and block update packets.
        tag.getCompound(AICraftingTable.MODID).remove(RESULT_OWNER);
        return tag;
    }
    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider registries) {
        super.onDataPacket(net, pkt, registries);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("container.aicraft."+mode());
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new AICraftingTableMenu(id,inventory,this);
    }
    public ItemStackHandler getInventory(){
        return this.inventory;
    }
    public IItemHandler getAutomationInventory() {
        return this.automationInventory;
    }
    public NonNullList<ItemStack> getDropList(){
        NonNullList<ItemStack> ret=NonNullList.create();
        for (int i = paidVanillaResult?0:1; i < inventory.getSlots(); i++) {
            ret.add(inventory.getStackInSlot(i));
        }
        return ret;
    }
    public void tick() {
        if (level != null && !level.isClientSide) {
            restoreKnownRecipe();
            if (this.progress > 0 && this.progress < RESULT_READY_PROGRESS - 1) {
                this.progress += 1;
                sync();
            }
        }
    }

    public String mode() {
        var b=getBlockState().getBlock();
        if(b==com.watermelon0117.aicraft.init.BlockInit.DECONSTRUCTOR.get())return "deconstructor";
        if(b==com.watermelon0117.aicraft.init.BlockInit.ENGINEERING_TABLE.get())return "engineering";
        return "alchemy";
    }
    public Player recipePlayer;
    public java.util.UUID resultOwner;
    public boolean restoreKnownRecipe() {
        if(mode().equals("engineering")||suppressRecipeRecall||level==null||level.isClientSide||progress!=0||!inventory.getStackInSlot(0).isEmpty())return false;
        var input=copyInputGrid();if(input.isEmpty())return false;
        var crafting=net.minecraft.world.item.crafting.CraftingInput.of(3,3,java.util.Arrays.asList(input.items));
        var existing=mode().equals("alchemy")?com.watermelon0117.aicraft.common.SavedCraftingRecipe.existing(crafting,level):java.util.Optional.<net.minecraft.world.item.crafting.RecipeHolder<net.minecraft.world.item.crafting.CraftingRecipe>>empty();
        if(existing.isPresent()) {
            var output=existing.get().value().assemble(crafting,level.registryAccess());if(output.isEmpty())return false;
            int task=beginGeneration(input);if(task<0||!armGeneratedResult(task,output,input))return false;
            vanillaResult=true;authorizedResult=output.copy();inventory.setStackInSlot(0,output.copy());setChanged();sync();return true;
        }
        var known=com.watermelon0117.aicraft.common.RecipeManager.get().match(input.items,mode(),recipePlayer==null?null:recipePlayer.getUUID());
        if(known.isEmpty())return false;
        int task=beginGeneration(input);return task>=0&&armGeneratedResult(task,known,input);
    }
    private boolean suppressRecipeRecall;
    public void suspendRecipeRecall() {suppressRecipeRecall=true;}
    public void resumeRecipeRecall() {suppressRecipeRecall=false;}

    public int getProgress() {
        return progress;
    }

    public ItemStackArray copyInputGrid() {
        ItemStack[] stacks = new ItemStack[9];
        for (int i = 0; i < stacks.length; i++) {
            stacks[i] = inventory.getStackInSlot(i + 1).copy();
        }
        return new ItemStackArray(stacks);
    }

    public boolean inputGridMatches(ItemStackArray snapshot) {
        return snapshot != null && copyInputGrid().equals(snapshot);
    }

    public int beginGeneration(ItemStackArray snapshot) {
        if (snapshot == null || snapshot.isEmpty() || !inputGridMatches(snapshot)
                || progress != 0 || !inventory.getStackInSlot(0).isEmpty()) {
            return -1;
        }
        return startGeneration();
    }

    public int beginRegeneration(ItemStackArray snapshot, ItemStack expectedResult) {
        if (resultOwner!=null&&(recipePlayer==null||!resultOwner.equals(recipePlayer.getUUID())))return -1;
        if (snapshot == null || snapshot.isEmpty() || !inputGridMatches(snapshot)
                || !isGeneratedResultReady()
                || !ItemStack.matches(inventory.getStackInSlot(0), expectedResult)) {
            return -1;
        }
        return startGeneration();
    }

    private int startGeneration() {
        taskID++;
        clearResultAuthorization();
        resultOwner=recipePlayer==null?null:recipePlayer.getUUID();
        inventory.setStackInSlot(0, ItemStack.EMPTY);
        progress = 10;
        setChanged();
        sync();
        return taskID;
    }

    public boolean armGeneratedResult(int expectedTaskID, ItemStack result, ItemStackArray snapshot) {
        if (!isGenerationActive(expectedTaskID, snapshot) || result.isEmpty()) {
            return false;
        }
        int batch=result.getMaxStackSize();
        for (ItemStack ingredient:snapshot.items) if(!ingredient.isEmpty()) batch=Math.min(batch,ingredient.getCount());
        authorizedResult = result.copyWithCount(batch);
        readyRecipe = ItemStackArray.deepCopy(snapshot);
        inventory.setStackInSlot(0, authorizedResult.copy());
        progress = RESULT_READY_PROGRESS;
        setChanged();
        sync();
        return true;
    }

    public boolean isGenerationActive(int expectedTaskID, ItemStackArray snapshot) {
        return expectedTaskID == taskID && progress > 0 && progress < RESULT_READY_PROGRESS
                && inventory.getStackInSlot(0).isEmpty() && inputGridMatches(snapshot);
    }

    public boolean failGeneration(int expectedTaskID) {
        if (expectedTaskID != taskID) {
            return false;
        }
        cancelOperation();
        return true;
    }

    public boolean isGeneratedResultReady() {
        ItemStack output = inventory.getStackInSlot(0);
        return progress == RESULT_READY_PROGRESS && readyRecipe != null && (!readyRecipe.isEmpty()||paidVanillaResult)
                && inputGridMatches(readyRecipe) && !output.isEmpty() && output.getCount() > 0
                && ItemStack.matches(output, authorizedResult);
    }

    public int ingredientCost(ItemStack taken){return vanillaResult?(paidVanillaResult?0:1):taken.getCount();}
    public ItemStack craftingRemainder(int slot) {
        if(!vanillaResult||paidVanillaResult||level==null)return ItemStack.EMPTY;
        var input=net.minecraft.world.item.crafting.CraftingInput.ofPositioned(3,3,java.util.Arrays.asList(copyInputGrid().items));
        var recipe=com.watermelon0117.aicraft.common.SavedCraftingRecipe.existing(input.input(),level);if(recipe.isEmpty())return ItemStack.EMPTY;
        int row=slot/3-input.top(),col=slot%3-input.left();
        if(row<0||col<0||row>=input.input().height()||col>=input.input().width())return ItemStack.EMPTY;
        return recipe.get().value().getRemainingItems(input.input()).get(row*input.input().width()+col).copy();
    }
    public boolean isVanillaResult(){return vanillaResult;}
    public boolean finishResultTake(ItemStack taken) {
        if (!canFinishResultTake(taken)) {
            return false;
        }
        consumingResult=true;
        return true;
    }

    public boolean canFinishResultTake(ItemStack taken) {
        return progress == RESULT_READY_PROGRESS && readyRecipe != null && inputGridMatches(readyRecipe)
                && !taken.isEmpty() && taken.getCount()>0 && taken.getCount()<=authorizedResult.getCount()
                && ItemStack.isSameItemSameComponents(taken, authorizedResult);
    }

    public void completeBatchTake() {
        consumingResult=false;
        if(vanillaResult)paidVanillaResult=true;
        ItemStack remaining=inventory.getStackInSlot(0);
        if (!remaining.isEmpty()) {
            authorizedResult=remaining.copy();readyRecipe=new ItemStackArray();
            for(int i=0;i<9;i++)readyRecipe.items[i]=inventory.getStackInSlot(i+1).copy();
            progress=RESULT_READY_PROGRESS;
        } else { taskID++;progress=0;clearResultAuthorization(); }
        setChanged();sync();
    }

    public void cancelOperation() {
        taskID++;
        progress = 0;
        clearResultAuthorization();
        if (!inventory.getStackInSlot(0).isEmpty()) {
            inventory.setStackInSlot(0, ItemStack.EMPTY);
        }
        setChanged();
        sync();
    }

    private void sync() {
        if (level != null) {
            level.sendBlockUpdated(getBlockPos(), level.getBlockState(getBlockPos()), level.getBlockState(getBlockPos()), Block.UPDATE_ALL);
        }
    }

    private void clearResultAuthorization() {
        resultOwner = null;
        readyRecipe = null;vanillaResult=false;paidVanillaResult=false;
        authorizedResult = ItemStack.EMPTY;
    }
}
