package com.watermelon0117.aicraft.client.screen;

import com.watermelon0117.aicraft.client.preview.Scale;
import com.watermelon0117.aicraft.client.preview.Workshop;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** In-world workstation UI. Retains the original menu, slot indices and packet handlers. */
public class AICraftingTableScreen extends AbstractContainerScreen<AICraftingTableMenu> {
    private Workshop workshop;
    private Scale scale;
    private boolean action;
    // Keep this public ABI for the unmodified CPlaceGhostRecipePacket handler.
    public final CustomRecipeBookComponent recipeBookComponent=new CustomRecipeBookComponent(){
        @Override public void setupGhostRecipe(ItemStack[] recipe){
            super.setupGhostRecipe(recipe);
            if(workshop!=null)workshop.ghost(recipe);
        }
    };
    public AICraftingTableScreen(AICraftingTableMenu menu,Inventory inv,Component title){
        super(menu,inv,title);imageWidth=512;imageHeight=334;
    }
    @Override protected void init(){
        super.init();leftPos=0;topPos=0;scale=Scale.fit(width,height);
        int mode=switch(menu.blockEntity.mode()){case "engineering"->1;case "deconstructor"->2;default->0;};
        if(workshop==null)workshop=new Workshop(menu,mode,font,this::onClose,i->{
            if(menu.getCarried().isEmpty()&&menu.slots.get(i).hasItem())
                slotClicked(menu.slots.get(i),i,0,ClickType.QUICK_MOVE);
        });
    }
    public void handleIdeaPacket(ItemStack[] recipe,ItemIdeas payload,boolean err,Component msg,boolean restore){
        if(workshop!=null)workshop.receive(recipe,payload,err,msg,restore);
    }
    @Override public void containerTick(){super.containerTick();workshop.tick();}

    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        renderTransparentBackground(g);
        scale.start(g);
        super.render(g,scale.mx(mx),scale.my(my),dt);
        scale.end(g);
        if(menu.getCarried().isEmpty()){
            // Both the recipe book and the ghost grid use native item tooltips. Render
            // after scale.end so NeoForge can wrap and position them in window units.
            ItemStack item=workshop.tooltipItem();
            String text=workshop.tooltipText();
            if(item!=null&&!item.isEmpty())g.renderTooltip(font,item,mx,my);
            else if(text!=null)g.renderComponentTooltip(font,java.util.List.of(Component.literal(text)),mx,my);
            else if(!workshop.modal())renderTooltip(g,mx,my);
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt){renderBg(g,dt,mx,my);}
    @Override protected void renderBg(GuiGraphics g,float dt,int mx,int my){workshop.draw(g,mx,my,dt);}
    @Override protected void renderLabels(GuiGraphics g,int mx,int my){
        g.pose().pushPose();g.pose().translate(0,0,180);
        workshop.drawPattern();
        g.pose().popPose();
        if(hoveredSlot!=null&&hoveredSlot.index>0){
            var cell=workshop.cell(hoveredSlot.index);
            if(cell!=null)g.fill(cell.x()+1,cell.y()+1,cell.x()+cell.size()-1,cell.y()+cell.size()-1,350,0x2278ebd5);
        }
    }
    @Override protected void renderSlot(GuiGraphics g,Slot slot){
        var c=workshop.cell(slot.index);if(c==null)return;
        int pad=slot.index==0?1:slot.index>=10?3:4;
        float size=(c.size()-pad*2)/16f;
        g.pose().pushPose();g.pose().translate(c.x()+pad,c.y()+pad,0);
        g.pose().scale(size,size,1);g.pose().translate(-slot.x,-slot.y,0);
        if(slot.index==0&&slot.hasItem())g.renderItem(slot.getItem(),slot.x,slot.y);
        else super.renderSlot(g,slot);
        g.pose().popPose();
    }
    @Override protected void renderSlotHighlight(GuiGraphics g,Slot slot,int mx,int my,float dt){
        if(slot.index==0){
            var c=workshop.cell(0);
            if(c!=null)g.fill(c.x()+4,c.y()+c.size(),c.x()+c.size()-4,c.y()+c.size()+1,0xff78ebd5);
        }
    }
    @Override protected boolean isHovering(int x,int y,int w,int h,double mx,double my){
        for(Slot slot:menu.slots)if(slot.x==x&&slot.y==y&&slot.isActive()){
            var c=workshop.cell(slot.index);
            return c!=null&&c.contains(mx,my);
        }
        return false;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        int mx=scale.mx(x),my=scale.my(y);
        action=workshop.click(mx,my,button);
        return action||super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        int mx=scale.mx(x),my=scale.my(y);
        boolean consumed=action;action=false;
        if(workshop.release(mx,my,button)||consumed||workshop.modal())return true;
        return super.mouseReleased(mx,my,button);
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        int mx=scale.mx(x),my=scale.my(y);
        double sx=dx/scale.factor(),sy=dy/scale.factor();
        return workshop.drag(mx,my,b,sx,sy)||action||workshop.modal()||super.mouseDragged(mx,my,b,sx,sy);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        return workshop.scroll(scale.mx(x),scale.my(y),dx,dy)||super.mouseScrolled(scale.mx(x),scale.my(y),dx,dy);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(workshop.key(key,scan,mods))return true;
        if(workshop.modal()&&key!=256&&!minecraft.options.keyInventory.matches(key,scan))return true;
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean charTyped(char c,int mods){return workshop.typed(c,mods)||super.charTyped(c,mods);}
}
