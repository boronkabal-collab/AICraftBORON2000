package com.watermelon0117.aicraft.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.init.ItemInit;
import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.network.SGenIdeaPacket;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import com.watermelon0117.aicraft.network.PacketHandler;
import com.watermelon0117.aicraft.network.SSelectIdeaPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.language.LanguageManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public class AICraftingTableScreen extends AbstractContainerScreen<AICraftingTableMenu> {
    private static final ResourceLocation CRAFTING_TABLE_LOCATION_1 = ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "textures/gui/ai_crafting_table_1.png");
    private static final ResourceLocation CRAFTING_TABLE_LOCATION_2 = ResourceLocation.fromNamespaceAndPath(AICraftingTable.MODID, "textures/gui/ai_crafting_table_2.png");

    private enum State {INITIAL, GENERATING, GENERATED, PROGRESS}

    private State state;
    private ItemStackArray currentRecipe;
    private ItemIdeas itemIdeas;
    private boolean error = false;
    private boolean first = true;
    private boolean awaitingItemGeneration;
    private boolean awaitingRegeneration;
    private int awaitingItemGenerationTicks;

    private boolean showJobs;
    private Button jobsToggle, jobsPrev, jobsNext;
    private final Button[] stopJobs=new Button[3];
    private final String[] stopJobIds=new String[3];
    private String mechanicDraft="";
    private net.minecraft.client.gui.components.MultiLineEditBox mechanicEditor;
    private Button sendMechanic;
    private int editorX,editorY,editorWidth,editorHeight;
    private Button mainBtn, reBtn;
    private ImageButton bookBtn;
    private OptionsComponent options;
    public final CustomRecipeBookComponent recipeBookComponent = new CustomRecipeBookComponent();

    public AICraftingTableScreen(AICraftingTableMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth=176; imageHeight=166; inventoryLabelY=76;
    }

    @Override
    protected void init() {
        if(menu.blockEntity.mode().equals("engineering"))imageWidth=Math.min(360,width-12);
        super.init();
        titleLabelX = 8;
        if(menu.blockEntity.mode().equals("engineering")) {
            editorWidth=imageWidth-184;editorHeight=166;
            editorX=leftPos+180;editorY=topPos;
            mechanicEditor=addRenderableWidget(new net.minecraft.client.gui.components.MultiLineEditBox(font,editorX+6,editorY+46,editorWidth-12,78,
                Component.literal("Опиши желаемую механику…"),Component.literal("Пожелания к механике")));
            mechanicEditor.setCharacterLimit(com.watermelon0117.aicraft.common.EngineeringRequests.MAX_PREFERENCE_LENGTH-24);
            mechanicEditor.setValue(mechanicDraft);mechanicEditor.setValueListener(value->mechanicDraft=value);
            sendMechanic=addRenderableWidget(Button.builder(Component.literal("Отправить"),button->{
                PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.SEngineeringRequestPacket(menu.blockEntity.getBlockPos(),"@engineering-slot:0\n"+mechanicDraft));
                mechanicEditor.setFocused(false);setFocused(null);
            }).bounds(editorX+6,editorY+140,editorWidth-12,20).build());
            jobsToggle=addRenderableWidget(Button.builder(Component.literal("Мои заявки"),b->{showJobs=!showJobs;updateJobs();}).bounds(editorX+6,editorY+2,editorWidth-12,18).build());
            jobsPrev=addRenderableWidget(Button.builder(Component.literal("←"),b->requestPage(-1)).bounds(editorX+6,editorY+143,24,18).build());
            jobsNext=addRenderableWidget(Button.builder(Component.literal("→"),b->requestPage(1)).bounds(editorX+editorWidth-30,editorY+143,24,18).build());
            for(int i=0;i<3;i++){final int row=i;stopJobs[i]=addRenderableWidget(Button.builder(Component.literal("Стоп"),b->{
                var jobs=com.watermelon0117.aicraft.client.EngineeringPlayerList.ownJobs;
                if(stopJobIds[row]!=null){
                    String id=stopJobIds[row];
                    PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.SEngineeringRequestPacket(menu.blockEntity.getBlockPos(),"@engineering-stop:"+id));
                    for(var item:jobs){var job=item.getAsJsonObject();if(id.equals(job.get("request_id").getAsString()))job.addProperty("phase","stopping");}updateJobs();
                }
            }).bounds(editorX+editorWidth-55,editorY+41+i*33,49,18).build());}
            updateJobs();
        }
        mainBtn = addRenderableWidget(Button.builder(Component.literal("Идеи"), this::btnPress).bounds(leftPos + 67, topPos + 34, 26, 17).build());
        reBtn = addRenderableWidget(Button.builder(Component.literal("↻"), this::reBtnPress).bounds(leftPos + 150, topPos + 58, 18, 16).build());

        recipeBookComponent.init(width, height, minecraft, menu);
        options = addRenderableWidget(new OptionsComponent());
        options.init(leftPos, topPos, this::optBtnPress);

        bookBtn = addRenderableWidget(new ImageButton(leftPos + 70, topPos + 56, 20, 18, RecipeBookComponent.RECIPE_BUTTON_SPRITES, btn -> {
            recipeBookComponent.toggleVisibility();
            leftPos = recipeBookComponent.updateScreenPosition(width, imageWidth);
            updateWidgetPos();
        }));

        if(menu.blockEntity.singleInput()){bookBtn.visible=false;recipeBookComponent.visible=false;}
        addWidget(recipeBookComponent);
        setInitialFocus(recipeBookComponent);


        if (first) {
            if (menu.hasCraftResult || menu.blockEntity.getProgress() > 0) setProgress();
            else setInitial();
            currentRecipe = new ItemStackArray(menu);
            first = false;
        } else {
            mainBtn.visible = state != State.PROGRESS && !menu.blockEntity.mode().equals("engineering");
            setRegenerateButtonAvailable(state == State.PROGRESS && hasReadyGeneratedResult());
        }
    }

    private void requestPage(int delta){
        int page=com.watermelon0117.aicraft.client.EngineeringPlayerList.jobPage+delta;
        PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.SEngineeringRequestPacket(menu.blockEntity.getBlockPos(),"@engineering-page:"+Math.max(0,page)));
    }
    private void updateJobs(){
        if(jobsToggle==null)return;
        mechanicEditor.visible=!showJobs;sendMechanic.visible=!showJobs;
        jobsToggle.setMessage(Component.literal(showJobs?"← Новая заявка":"Мои заявки ("+com.watermelon0117.aicraft.client.EngineeringPlayerList.jobTotal+")"));
        jobsPrev.visible=jobsNext.visible=showJobs;
        jobsPrev.active=com.watermelon0117.aicraft.client.EngineeringPlayerList.jobPage>0;
        jobsNext.active=(com.watermelon0117.aicraft.client.EngineeringPlayerList.jobPage+1)*3<com.watermelon0117.aicraft.client.EngineeringPlayerList.jobTotal;
        var jobs=com.watermelon0117.aicraft.client.EngineeringPlayerList.ownJobs;
        for(int i=0;i<3;i++)if(stopJobs[i]!=null){
            stopJobs[i].visible=showJobs&&i<jobs.size();
            stopJobs[i].active=i<jobs.size()&&!jobs.get(i).getAsJsonObject().get("phase").getAsString().equals("stopping");
        }
    }
    private void renderJobs(GuiGraphics g){
        var jobs=com.watermelon0117.aicraft.client.EngineeringPlayerList.ownJobs;
        java.util.Arrays.fill(stopJobIds,null);
        g.drawString(font,"Заявки · "+com.watermelon0117.aicraft.client.EngineeringPlayerList.jobTotal,editorX+6,editorY+24,0x404040,false);
        if(jobs.isEmpty())g.drawString(font,"Нет активных заявок",editorX+6,editorY+54,0x404040,false);
        for(int i=0;i<jobs.size();i++){
            var job=jobs.get(i).getAsJsonObject();stopJobIds[i]=job.get("request_id").getAsString();int y=editorY+39+i*33;
            var lines=font.split(Component.literal(job.get("name").getAsString()),editorWidth-68);
            for(int n=0;n<Math.min(2,lines.size());n++)g.drawString(font,lines.get(n),editorX+6,y+n*9,0x202020,false);
            String phase=job.get("phase").getAsString();String label=switch(phase){case "pending","retry_pending"->"В очереди";case "stopping"->"Завершаем…";case "awaiting_game"->"Проверка";default->"В работе";};
            g.drawString(font,label+" · "+job.get("progress").getAsInt()+"%",editorX+6,y+20,0x404040,false);
        }
        g.drawCenteredString(font,(com.watermelon0117.aicraft.client.EngineeringPlayerList.jobPage+1)+" / "+Math.max(1,(com.watermelon0117.aicraft.client.EngineeringPlayerList.jobTotal+2)/3),editorX+editorWidth/2,editorY+148,0x404040);
    }

    private void updateWidgetPos() {
        bookBtn.setPosition(leftPos + 70, topPos + 56);
        options.updateWidgetPos(leftPos, topPos);
        mainBtn.setPosition(leftPos + (menu.blockEntity.mode().equals("deconstructor")?50:67), topPos + 34);
        reBtn.setPosition(leftPos + 150, topPos + 58);
        if(mechanicEditor!=null) {
            sendMechanic.active=true;sendMechanic.setMessage(Component.literal(menu.engineeringActivity(1)>=2?"В очередь":"Отправить"));
            editorX=leftPos+180;editorY=topPos;
            mechanicEditor.setPosition(editorX+6,editorY+46);
            sendMechanic.setPosition(editorX+6,editorY+140);

        }
    }

    private void setInitial() {
        mainBtn.setMessage(Component.literal(menu.blockEntity.mode().equals("engineering")?"Механика":menu.blockEntity.mode().equals("deconstructor")?"Разбор":"Идеи"));
        if(!menu.blockEntity.mode().equals("alchemy"))mainBtn.setWidth(menu.blockEntity.mode().equals("deconstructor")?44:52);
        if(menu.blockEntity.mode().equals("deconstructor"))mainBtn.setX(leftPos+50);
        awaitingItemGeneration = false;
        awaitingRegeneration = false;
        awaitingItemGenerationTicks = 0;
        mainBtn.visible = !menu.blockEntity.mode().equals("engineering");
        setRegenerateButtonAvailable(false);
        options.visible = false;
        state = State.INITIAL;
    }

    private void setProgress() {
        mainBtn.visible = false;
        setRegenerateButtonAvailable(hasReadyGeneratedResult());
        options.visible = false;
        state = State.PROGRESS;
    }

    private void setGenerating() {
        if (state != State.INITIAL && state != State.GENERATING && state != State.GENERATED && state != State.PROGRESS)
            throw new IllegalStateException();
        setRegenerateButtonAvailable(false);
        options.visible = false;
        error = false;
        state = State.GENERATING;
    }

    private void setGenerated(ItemIdeas idea) {
        if (state != State.GENERATING)
            throw new IllegalStateException();
        setRegenerateButtonAvailable(false);
        options.setMessage(idea.names);
        mainBtn.visible = true;
        mainBtn.setMessage(Component.literal("Ещё"));
        this.itemIdeas = idea;
        state = State.GENERATED;
    }

    private void setRegenerateButtonAvailable(boolean available) {
        available=available&&!menu.blockEntity.mode().equals("engineering")&&!menu.blockEntity.isVanillaResult();
        reBtn.visible = available;
        reBtn.active = available;
    }

    private boolean hasReadyGeneratedResult() {
        return !awaitingItemGeneration
                && menu.blockEntity.getProgress() == AICraftingTableBlockEntity.RESULT_READY_PROGRESS
                && !menu.slots.get(0).getItem().isEmpty();
    }

    private void awaitItemGeneration() {
        error = false;
        awaitingRegeneration = menu.blockEntity.getProgress() == AICraftingTableBlockEntity.RESULT_READY_PROGRESS
                && MainItem.isMainItem(menu.slots.get(0).getItem());
        awaitingItemGeneration = true;
        awaitingItemGenerationTicks = 0;
        setProgress();
        setRegenerateButtonAvailable(false);
    }

    private void reBtnPress(Button button) {
        if (!hasReadyGeneratedResult()) return;
        setGenerating();
        PacketHandler.sendToServer(new SGenIdeaPacket(menu.blockEntity.getBlockPos(), currentRecipe, getLanguage(), true));
    }

    private void optBtnPress(Button button, int i) {
        if (state == State.GENERATED) {
            String id = itemIdeas.id[i];
            String name = itemIdeas.names[i];
            PacketHandler.sendToServer(new SSelectIdeaPacket(menu.blockEntity.getBlockPos(), id, name, currentRecipe.items, false));
            awaitItemGeneration();
        }
    }

    private void btnPress(Button button) {
        if(menu.blockEntity.mode().equals("engineering")) {
            PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.SEngineeringRequestPacket(menu.blockEntity.getBlockPos(),mechanicDraft));return;
        }
        if (state == State.INITIAL || state == State.GENERATED) {
            if (currentRecipe.isEmpty()) return;
            setGenerating();
            PacketHandler.sendToServer(new SGenIdeaPacket(menu.blockEntity.getBlockPos(), currentRecipe, getLanguage()));
        }
    }

    public void handleIdeaPacket(ItemStack[] recipe, ItemIdeas idea, boolean err, Component errorMessage,
                                 boolean restorePreviousState) {
        boolean sameRecipe = new ItemStackArray(menu).equals(new ItemStackArray(recipe));
        if (err && sameRecipe) {
            if (Minecraft.getInstance().player != null) {
                Minecraft.getInstance().player.sendSystemMessage(errorMessage);
            }
            error = true;
            if (restorePreviousState) {
                restoreAfterCraftLimit();
            } else {
                setInitial();
            }
        } else if (state == State.GENERATING) {
            if (sameRecipe) {
                setGenerated(idea);
            } else {
                System.out.println("Canceled, not putting ideas");
            }
        }
    }

    private void restoreAfterCraftLimit() {
        awaitingItemGeneration = false;
        awaitingRegeneration = false;
        awaitingItemGenerationTicks = 0;
        if (menu.blockEntity.getProgress() == AICraftingTableBlockEntity.RESULT_READY_PROGRESS
                && MainItem.isMainItem(menu.slots.get(0).getItem())) {
            setProgress();
            return;
        }
        if (itemIdeas != null) {
            mainBtn.visible = true;
            setRegenerateButtonAvailable(false);
            options.visible = true;
            state = State.GENERATED;
            return;
        }
        setInitial();
    }

    @Override
    public void containerTick() {
        super.containerTick();
        if(mechanicEditor!=null)updateJobs();
        ItemStackArray updatedRecipe = new ItemStackArray(menu);
        if (!currentRecipe.equals(updatedRecipe)) {
            if (menu.blockEntity.getProgress() > 0 || MainItem.isMainItem(menu.slots.get(0).getItem())) {
                setProgress();
            } else {
                setInitial();
            }
            currentRecipe = updatedRecipe;
        }

        int progress = menu.blockEntity.getProgress();
        boolean hasGeneratedOutput = MainItem.isMainItem(menu.slots.get(0).getItem());
        if (awaitingItemGeneration) {
            boolean acknowledged = awaitingRegeneration
                    ? progress != AICraftingTableBlockEntity.RESULT_READY_PROGRESS || !hasGeneratedOutput
                    : progress > 0 || hasGeneratedOutput;
            if (acknowledged) {
                awaitingItemGeneration = false;
                awaitingRegeneration = false;
                awaitingItemGenerationTicks = 0;
            } else if (awaitingItemGenerationTicks++ < 100) {
                setRegenerateButtonAvailable(false);
                return;
            } else {
                setInitial();
                return;
            }
        }

        if (state == State.GENERATING) return;
        if (progress > 0 || hasGeneratedOutput) {
            awaitingItemGeneration = false;
            awaitingItemGenerationTicks = 0;
            if (state != State.PROGRESS) {
                setProgress();
            }
            setRegenerateButtonAvailable(hasReadyGeneratedResult());
        } else if (state == State.PROGRESS) {
            setInitial();
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
        renderBackground(guiGraphics, mouseX, mouseY, partialTicks);
        if (state != State.PROGRESS) {
            Slot slot = menu.slots.get(0);
            menu.slots.remove(0);
            super.render(guiGraphics, mouseX, mouseY, partialTicks);
            menu.slots.add(0, slot);
        } else
            super.render(guiGraphics, mouseX, mouseY, partialTicks);

        recipeBookComponent.render(guiGraphics, mouseX, mouseY, partialTicks);
        recipeBookComponent.renderGhostRecipe(guiGraphics, leftPos, topPos, true, partialTicks);
        renderTooltip(guiGraphics, mouseX, mouseY);
        recipeBookComponent.renderTooltip(guiGraphics, leftPos, topPos, mouseX, mouseY);

        if (state == State.GENERATING)
            guiGraphics.drawString(this.font, Component.translatable("gui.aicraft.ai_crafting_table.generating"), leftPos + 102, topPos + 20, 4210752, false);
        if (error)
            guiGraphics.drawString(this.font, Component.translatable("gui.aicraft.ai_crafting_table.error"), leftPos + 102, topPos + 20, 4210752, false);
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTicks, int mouseX, int mouseY) {
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1.0F,1.0F,1.0F,1.0F);
        ResourceLocation texture=state==State.PROGRESS?CRAFTING_TABLE_LOCATION_2:CRAFTING_TABLE_LOCATION_1;
        guiGraphics.blit(texture,leftPos,topPos,0,0,176,imageHeight);
        if(menu.blockEntity.singleInput()){
            guiGraphics.fill(leftPos+8,topPos+16,leftPos+63,topPos+72,0xFFC6C6C6);
            guiGraphics.fill(leftPos+26,topPos+34,leftPos+44,topPos+52,0xFF373737);
            guiGraphics.fill(leftPos+27,topPos+35,leftPos+44,topPos+52,0xFFFFFFFF);
            guiGraphics.fill(leftPos+27,topPos+35,leftPos+43,topPos+51,0xFF8B8B8B);
        }
        if(menu.blockEntity.mode().equals("engineering"))guiGraphics.fill(leftPos+50,topPos+16,leftPos+171,topPos+73,0xFFC6C6C6);
        if(mechanicEditor!=null) {
            guiGraphics.fill(editorX,editorY,editorX+editorWidth,editorY+editorHeight,0xFFC6C6C6);
            if(showJobs){renderJobs(guiGraphics);}else{
            int agent=menu.engineeringActivity(3);
            String agentText=switch(agent){case 1->"Агент: следит за очередью";case 2->"Агент: работает";case 3->"Агент: ждёт игру";default->"Агент: нет связи";};
            guiGraphics.pose().pushPose();guiGraphics.pose().translate(editorX+6,editorY+23,0);guiGraphics.pose().scale(.75f,.75f,1);
            guiGraphics.drawString(font,agentText,0,0,agent==0?0xAA2222:0x226622,false);
            guiGraphics.drawString(font,"Очередь: "+menu.engineeringActivity(0)+" · Работа: "+menu.engineeringActivity(1),0,13,0x404040,false);
            guiGraphics.drawString(font,"Ждут игру: "+menu.engineeringActivity(2),0,26,0x404040,false);guiGraphics.pose().popPose();}
        }
        if(state==State.PROGRESS&&!menu.blockEntity.mode().equals("engineering"))
            guiGraphics.blit(texture,leftPos+66,topPos+34,0,167,menu.blockEntity.getProgress()/10,16);

    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if(mechanicEditor!=null&&!mechanicEditor.isMouseOver(mouseX,mouseY)) {
            mechanicEditor.setFocused(false);setFocused(null);
        }
        if (recipeBookComponent.mouseClicked(mouseX, mouseY, button)) {
            setFocused(recipeBookComponent);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(mechanicEditor!=null&&mechanicEditor.isFocused())return mechanicEditor.mouseDragged(x,y,button,dx,dy);
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if(mechanicEditor!=null&&mechanicEditor.isFocused()) {
            if(key==256){mechanicEditor.setFocused(false);setFocused(null);return true;}
            mechanicEditor.keyPressed(key,scan,modifiers);return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }
    @Override public boolean charTyped(char character,int modifiers) {
        if(mechanicEditor!=null&&mechanicEditor.isFocused())return mechanicEditor.charTyped(character,modifiers);
        return super.charTyped(character,modifiers);
    }
    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        String[] msg = options.visible ? options.idea : null;
        super.init(minecraft, width, height);
        leftPos = recipeBookComponent.updateScreenPosition(this.width, imageWidth);
        updateWidgetPos();
        if (msg != null) options.setMessage(msg);
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int mouseButton, ClickType type) {
        super.slotClicked(slot, slotId, mouseButton, type);
        recipeBookComponent.slotClicked(slot);
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop, int button) {
        boolean outside = mouseX < guiLeft || mouseY < guiTop || mouseX >= guiLeft + imageWidth || mouseY >= guiTop + imageHeight;
        return recipeBookComponent.hasClickedOutside(mouseX, mouseY, leftPos, topPos, imageWidth, imageHeight, button) && outside;
    }

    private static String getLanguage() {
        LanguageManager langManager = Minecraft.getInstance().getLanguageManager();
        return langManager.getSelected(); // e.g. "en_us"
    }

    private static class InvisibleButton extends Button {
        protected InvisibleButton(int x, int y, int width, int height, OnPress onPress) {
            super(x, y, width, height, Component.empty(), onPress, supplier -> supplier.get());
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
        }
    }
}
