package com.watermelon0117.aicraft.client.preview;

import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import com.watermelon0117.aicraft.client.EngineeringPlayerList;
import com.watermelon0117.aicraft.common.EngineeringRequests;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.common.RecipeManager;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import com.watermelon0117.aicraft.network.*;
import java.util.ArrayList;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import static com.watermelon0117.aicraft.client.preview.Ui.*;

/** The title gallery and the three in-world menus share one layout and different data sources. */
public final class Workshop {
    static final String[] TITLES={"Алхимический стол","Инженерный стол","Деконструктор"};
    /** Supplied only by distributions with a local engineering worker. */
    public static java.util.function.Supplier<String> localStatus=()->"";
    private final AICraftingTableMenu menu;
    private final DemoItems demo;
    private final int mode;
    private final Runnable close;
    private final IntConsumer transfer;
    private final RecipeBook book=new RecipeBook();
    private final Journal journal;
    private final MultiLineEditBox edit;
    private final Font font;
    private boolean history,recipes,help;
    private Ui ui;
    private ItemStackArray inputs;
    private ItemStack[] ghost;
    private ItemIdeas ideas;
    private int chosen;
    private String[] choices;
    private long busySince;
    private boolean requesting,delayed,creating,regenerating;
    private String notice="";
    private long noticeUntil;

    public Workshop(AICraftingTableMenu menu,int mode,Font font,Runnable close,IntConsumer transfer){
        this.menu=menu;this.mode=mode;this.close=close;this.font=font;this.transfer=transfer;
        demo=menu==null?new DemoItems(mode):null;
        journal=new Journal(demo!=null);
        edit=new MultiLineEditBox(font,289,129,201,79,Component.literal("Оставь поле пустым, и ИИ предложит механику сам."),Component.literal("Пожелание к механике")){
            @Override protected void renderBackground(GuiGraphics g){
                g.fill(getX(),getY(),getX()+getWidth(),getY()+getHeight(),0xff0a1420);
            }
            @Override public void renderWidget(GuiGraphics g,int mx,int my,float dt){
                // In 1.21.1 scissor rectangles are specified in window GUI units, not local pose units.
                var m=g.pose().last().pose();
                renderBackground(g);
                g.enableScissor((int)Math.floor(m.m30()+m.m00()*(getX()+1)),
                    (int)Math.floor(m.m31()+m.m11()*(getY()+1)),
                    (int)Math.ceil(m.m30()+m.m00()*(getX()+getWidth()-1)),
                    (int)Math.ceil(m.m31()+m.m11()*(getY()+getHeight()-1)));
                g.pose().pushPose();
                try {
                    g.pose().translate(0,-scrollAmount(),0);
                    renderContents(g,mx,my,dt);
                } finally {
                    g.pose().popPose();g.disableScissor();
                }
                renderDecorations(g);
            }
        };
        edit.setCharacterLimit(EngineeringRequests.MAX_PREFERENCE_LENGTH-24);
        if(demo!=null){
            if(mode==2)choices=demo.choices(true);
            if(mode==1)edit.setValue("При двойном прыжке выпускай из подошв голубое пламя. Сохрани расход пороха и перезарядку.");
        }else inputs=new ItemStackArray(menu);
    }
    private void note(String message){notice=message;noticeUntil=System.currentTimeMillis()+3400;}
    private ItemStack stack(int i){return menu.slots.get(i).getItem();}
    private boolean occupied(int i){return demo!=null?demo.ids[i]>=0:!stack(i).isEmpty();}
    private int count(int i){return demo!=null?demo.qty[i]:stack(i).getCount();}
    private String name(int i){
        if(!occupied(i))return "";
        return demo!=null?(i==0?demo.output:DemoItems.NAMES[demo.ids[i]]):stack(i).getHoverName().getString();
    }
    private boolean any(){for(int i=1;i<=(mode==0?9:1);i++)if(occupied(i))return true;return false;}
    private boolean usable(){return occupied(1)&&(demo!=null||
        !"minecraft".equals(BuiltInRegistries.ITEM.getKey(stack(1).getItem()).getNamespace()));}
    private boolean ready(){
        return mode!=1&&occupied(0)&&choices==null&&!requesting&&!creating&&
            (demo!=null||menu.blockEntity.getProgress()==AICraftingTableBlockEntity.RESULT_READY_PROGRESS||menu.blockEntity.isGeneratedResultReady());
    }
    private boolean vanilla(){return demo!=null?demo.ids[0]==22:menu.blockEntity.isVanillaResult();}
    public void ghost(ItemStack[] items){
        if(mode!=0||demo!=null)return;
        ghost=items==null||items.length!=9?null:new ItemStackArray(items).items;
        if(ghost!=null)note("Для рецепта не хватает материалов");
    }
    private boolean matchesPattern(){
        for(int i=1;i<=9;i++)if(!RecipeManager.sameIngredient(stack(i),ghost[i-1]))return false;
        return true;
    }
    public ItemStack tooltipItem(){return ui==null?null:ui.tooltipItem;}
    public String tooltipText(){return ui==null?null:ui.tooltipText;}
    public void tick(){
        if(menu==null)return;
        ItemStackArray now=new ItemStackArray(menu);
        if(!inputs.equals(now)){
            choices=null;ideas=null;requesting=false;delayed=false;creating=false;
            if(ghost!=null&&matchesPattern())ghost=null;
            inputs=now;
        }
        if(mode==0&&occupied(0)&&menu.blockEntity.isVanillaResult()
                &&menu.blockEntity.getProgress()==AICraftingTableBlockEntity.RESULT_READY_PROGRESS){
            requesting=false;delayed=false;creating=false;choices=null;ideas=null;
        }
        if(creating){
            int p=menu.blockEntity.getProgress();
            if(regenerating?(p!=AICraftingTableBlockEntity.RESULT_READY_PROGRESS||!occupied(0)):p>0||occupied(0))creating=false;
            else if(System.currentTimeMillis()-busySince>5500)creating=false;
        }
        if(requesting&&System.currentTimeMillis()-busySince>90000){
            // A slow provider can still answer the original, unchanged recipe.
            requesting=false;delayed=true;choices=null;note("Ответ задерживается. Можно повторить запрос.");
        }
    }
    public void receive(ItemStack[] grid,ItemIdeas payload,boolean error,Component message,boolean restore){
        if(menu==null||!new ItemStackArray(menu).equals(new ItemStackArray(grid)))return;
        if(error){
            if(Minecraft.getInstance().player!=null)Minecraft.getInstance().player.sendSystemMessage(message);
            note(message.getString());requesting=false;delayed=false;creating=false;
            if(restore&&ideas!=null&&(!occupied(0)||!MainItem.isMainItem(stack(0))))choices=ideas.names;
            else choices=null;
        }else if(requesting||delayed){
            requesting=false;delayed=false;ideas=payload;choices=payload.names;chosen=0;
        }
    }
    private void suggest(){
        if(!any()||requesting||creating)return;
        if(demo!=null){
            if(choices!=null)demo.round++;
            choices=demo.choices(mode==2);chosen=0;return;
        }
        tick();inputs=new ItemStackArray(menu);
        boolean reroll=ready();
        ghost=null;
        busySince=System.currentTimeMillis();requesting=true;delayed=false;
        PacketHandler.sendToServer(new SGenIdeaPacket(menu.blockEntity.getBlockPos(),inputs,
            Minecraft.getInstance().getLanguageManager().getSelected(),reroll));
    }
    private void make(){
        if(choices==null||requesting||creating)return;
        if(demo!=null){demo.create(mode==2,chosen);choices=null;return;}
        if(ideas==null||!inputs.equals(new ItemStackArray(menu)))return;
        busySince=System.currentTimeMillis();regenerating=occupied(0)&&MainItem.isMainItem(stack(0));creating=true;
        PacketHandler.sendToServer(new SSelectIdeaPacket(menu.blockEntity.getBlockPos(),ideas.id[chosen],ideas.names[chosen],inputs.items,false));
        choices=null;
    }
    private void request(String msg){
        if(menu!=null)PacketHandler.sendToServer(new SEngineeringRequestPacket(menu.blockEntity.getBlockPos(),msg));
    }
    private void submit(){
        if(history||!usable())return;
        edit.setFocused(false);
        journal.submitted(name(1));
        if(menu!=null){
            if(EngineeringPlayerList.jobPage>0)request("@engineering-page:0");
            request("@engineering-slot:0\n"+edit.getValue());note("Запрос отправлен на сервер");
        }
        history=true;
    }
    private void take(){
        if(!ready())return;
        if(demo==null){transfer.accept(0);return;}
        if(!demo.store(demo.ids[0],count(0))){note("Освободи место в инвентаре");return;}
        note("В инвентаре  ·  "+name(0));
        for(int i=0;i<10;i++)demo.put(i,-1,0);
        demo.output=null;
    }
    private void clear(){
        if(demo!=null){demo.clear();choices=null;}
        else if(menu.getCarried().isEmpty()){
            for(int i=1;i<=(mode==0?9:1);i++)if(occupied(i))transfer.accept(i);
        }
    }

    /** The slot indices never change. Native drag, quick-move and number keys use the same positions. */
    public record Cell(int x,int y,int size){
        public boolean contains(double a,double b){return a>=x&&a<x+size&&b>=y&&b<y+size;}
    }
    public boolean modal(){return help||recipes||history;}
    public Cell cell(int i){
        if(modal()||i<0||i>45)return null;
        if(i==0)return ready()?new Cell(352,87,78):null;
        if(i<10){
            if(mode!=0)return i==1?new Cell(18,79,46):null;
            return new Cell(18+32*((i-1)%3),79+32*((i-1)/3),29);
        }
        return new Cell(18+26*((i-10)%9),207+26*((i-10)/9)+(i>=37?6:0),24);
    }
    private void drawCell(Ui u,int i){
        Cell c=cell(i);if(c==null)return;
        boolean hover=c.contains(u.mx,u.my),active=hover||(demo!=null&&demo.focus==i);
        if(i!=0)u.box(c.x,c.y,c.size,c.size,active?0xff214047:0xff0d1824,active?MINT:i<10?0xff796b50:LINE);
        if(demo!=null){
            if(occupied(i)){
                u.sprite(demo.ids[i],c.x+2,c.y+2,c.size-4);
                if(count(i)>1&&i>0){
                    String num=""+count(i);
                    u.text(num,c.x+c.size-2-font.width(num),c.y+c.size-10,c.size-2,WHITE);
                }
            }
            u.hit(c.x,c.y,c.size,c.size,()->{
                if(i==0)take();
                else if(demo.move(i,mode))choices=null;
                else if(i>=10&&occupied(i))note(mode==1?"Выбери предмет мода":"Освободи ячейку на столе");
            });
        }
    }
    /** Draw over native slots, not in place of them. A mismatched stack stays clickable. */
    public void drawPattern(){
        if(ghost==null||modal())return;
        Ui u=ui;
        for(int i=1;i<=9;i++){
            ItemStack expected=ghost[i-1];
            if(RecipeManager.sameIngredient(stack(i),expected))continue;
            Cell c=cell(i);
            boolean conflict=occupied(i);
            int x=c.x+(conflict?15:4),y=c.y+(conflict?1:4),size=conflict?13:21;
            if(conflict){
                u.box(c.x,c.y,c.size,c.size,0,RED);
                u.box(x-1,y-1,size+2,size+2,INK,RED);
            }
            if(expected.isEmpty()){
                u.center("×",x+6,y+3,12,RED);
                if(u.over(x,y,size,size))u.tooltipText="Оставь эту ячейку пустой";
                continue;
            }
            u.item(expected,x,y,size);
            if(!conflict){
                u.g.pose().pushPose();u.g.pose().translate(0,0,180);
                u.fill(x,y,size,size,0x99132233);
                u.g.pose().popPose();
            }
            if(conflict?u.over(x,y,size,size):c.contains(u.mx,u.my))u.tooltipItem=expected;
        }
    }
    private void smallIcon(Ui u,int i,int x,int y,int size){
        if(demo!=null)u.sprite(demo.ids[i],x,y,size);else u.item(stack(i),x,y,size);
    }
    private void lines(Ui u,String s,int x,int y,int w,int max,int color,boolean center){
        int n=0;
        for(var row:font.split(Component.literal(s),w)){
            if(n>=max)break;
            u.g.drawString(font,row,center?x+(w-font.width(row))/2:x,y+12*n++,color,true);
        }
    }
    private String usage(int slot){
        if(demo!=null)return switch(demo.ids[slot]){
            case 1->"Shift + прыжок · Рывок за 1 порох. Перезарядка 3 с. После рывка ты медленно падаешь 5 с.";
            case 2->"ПКМ · Подсвечивает руды вблизи на 5 секунд.";
            case 4->"При попадании стрела замедляет цель на 2 секунды.";
            case 3->"Тёплый свет для подземных переходов.";
            case 22->"Обычный рецепт. Уголь и палка дают 4 факела.";
            default->"Предмет можно улучшить на инженерном столе.";
        };
        var tips=Screen.getTooltipFromItem(Minecraft.getInstance(),stack(slot));
        StringBuilder text=new StringBuilder();
        for(int i=1;i<tips.size()&&text.length()<220;i++){
            String line=tips.get(i).getString().strip();
            if(!line.isBlank())text.append(line).append(" ");
        }
        return text.isEmpty()?"Наведи курсор на предмет, чтобы узнать подробности.":text.toString();
    }
    private void openBook(){book.opened();recipes=true;}
    private void left(Ui u){
        u.fill(268,47,1,282,0xff796649);
        u.fill(18,183,233,1,LINE);
        u.text("Инвентарь",18,192,90,CREAM);
        u.text(demo!=null?"Нажми на предмет":"Shift + клик  ·  стопка",124,192,128,MID);
        for(int i=10;i<46;i++)drawCell(u,i);
        if(mode==0){
            if(ghost==null)u.text("Рецепт",18,58,87,CREAM);
            else u.button("Скрыть схему",18,52,94,20,false,true,()->ghost=null);
            u.button("Книга рецептов",142,52,109,20,false,true,this::openBook);
            for(int i=1;i<10;i++)drawCell(u,i);
            u.text(ready()?"Расход при выдаче":"На один предмет",127,81,123,GOLD);
            var cost=new ArrayList<Integer>();
            int[] amounts=new int[9];
            int amount=ready()?(demo==null?menu.blockEntity.ingredientCost(stack(0)):vanilla()?1:count(0)):1;
            for(int i=1;i<10;i++)if(occupied(i)){
                int k=0;
                for(;k<cost.size();k++){
                    int other=cost.get(k);
                    if(demo!=null?demo.ids[i]==demo.ids[other]:ItemStack.isSameItemSameComponents(stack(i),stack(other)))break;
                }
                if(k==cost.size())cost.add(i);
                amounts[k]+=amount;
            }
            if(cost.isEmpty())lines(u,ghost==null?"Добавь материалы или выбери рецепт в книге.":
                    "Наведи на силуэт, чтобы узнать нужный материал.",127,101,122,4,MID,false);
            for(int k=0;k<cost.size();k++){
                int i=cost.get(k);
                if(cost.size()<=3){
                    int y=97+k*18;
                    smallIcon(u,i,126,y,15);u.text(name(i),145,y+4,79,WHITE);u.text("×"+amounts[k],229,y+4,22,CREAM);
                    if(menu!=null&&u.over(126,y,125,16))u.tooltipItem=stack(i);
                }else{
                    int x=126+(k%3)*42,y=95+k/3*17;
                    smallIcon(u,i,x,y,15);u.text("×"+amounts[k],x+16,y+4,24,WHITE);
                    if(menu!=null&&u.over(x,y,42,16))u.tooltipItem=stack(i);
                }
            }
            u.button("Очистить сетку",126,153,125,19,false,any(),this::clear);
        }else{
            boolean eng=mode==1;
            u.text(eng?"Предмет для улучшения":"Предмет для разбора",18,58,181,CREAM);
            u.button("Вернуть",196,52,55,18,false,occupied(1),this::clear);
            drawCell(u,1);
            u.title(occupied(1)?name(1):"Выбери предмет",74,81,177,CREAM);
            if(occupied(1)){
                if(eng)lines(u,usage(1),74,101,178,4,WHITE,false);
                else {u.text("Один предмет даёт один компонент.",74,103,176,WHITE);u.text("В ячейке  ×"+count(1),74,122,175,MID);}
            }else lines(u,eng?"Положи сюда предмет из алхимического стола.":"Положи сюда предмет, чтобы разобрать его.",74,103,175,3,MID,false);
            u.box(18,153,233,20,0xff112e36,0xff315259);
            u.text(eng?"Предмет останется у тебя.":"Заберёшь компонент — предмет исчезнет.",24,159,221,MINT);
        }
    }
    private void engineer(Ui u,float dt){
        u.button("Новая заявка",288,53,98,22,!history,true,()->history=false);
        u.button("Мои заявки · "+journal.count(),390,53,104,22,history,true,()->{history=true;edit.setFocused(false);});
        if(history){journal.draw(u,this::request);return;}
        u.title("Как изменить механику?",288,91,204,CREAM);
        u.text("Опиши действие и его ограничения.",288,110,205,MID);
        u.box(287,127,205,83,0xff0a1420,edit.isFocused()?MINT:0xff586c7a);
        edit.render(u.g,u.mx,u.my,dt);
        u.text("Очистить",288,213,60,GOLD);u.hit(283,210,63,18,()->edit.setValue(""));
        u.fill(288,231,205,1,LINE);
        boolean valid=usable();
        if(valid){
            u.text("Изменятся все копии предмета.",288,238,205,MID);
            u.text("При отказе старая версия сохранится.",288,250,205,MID);
        }else lines(u,occupied(1)?"Ванильные предметы Minecraft изменять нельзя.":"Положи на стол предмет из мода.",288,238,205,2,MID,false);
        String local=menu==null?"":localStatus.get();
        if(menu==null)u.text("Демо  ·  Без отправки на сервер",288,280,205,MINT);
        else if(!local.isBlank()){
            u.text("Одиночная игра",288,266,205,CREAM);
            u.text(local,288,279,205,local.startsWith("Ошибка")?RED:MINT);
            if(u.over(288,264,205,26))u.tooltipText=local;
        }else{
            int state=menu.engineeringActivity(3);
            String agent=switch(state){
                case 1->"Агент следит за очередью";
                case 2->"Агент работает";
                case 3->"Агент ждёт игру";
                default->"Нет связи с агентом";
            };
            u.text(agent,288,266,205,state==0?RED:MINT);
            u.text("Очередь "+menu.engineeringActivity(0)+" · В работе "+menu.engineeringActivity(1)
                    +" · Ждут игру "+menu.engineeringActivity(2),288,279,205,WHITE);
        }
        String send=menu!=null&&local.isBlank()&&menu.engineeringActivity(1)>=2?"В очередь":
                edit.getValue().isBlank()?"Придумать за меня":"Отправить заявку";
        u.button(send,288,296,205,24,true,valid,this::submit);
    }
    private void right(Ui u){
        boolean d=mode==2;
        if(!requesting&&choices!=null){
            u.center(d?"РАЗБОР":"АЛХИМИЯ",391,60,197,GOLD);
            u.label(d?"Выбери компонент":"Выбери идею",391,83,202,CREAM,1.45f,true);
            u.center(d?"Можно извлечь только один.":"Внешний вид появится после создания.",391,106,206,MID);
            for(int i=0;i<3;i++){
                final int k=i;int y=126+i*40;boolean on=chosen==i;
                u.box(288,y,205,34,on?0xff193b40:0xff142331,on?MINT:u.over(288,y,205,34)?GOLD:LINE);
                u.center(new String[]{"I","II","III"}[i],304,y+13,18,on?MINT:GOLD);
                u.text(choices[i],321,y+13,148,on?CREAM:WHITE);
                if(u.over(288,y,205,34)&&font.width(choices[i])>148)u.tooltipText=choices[i];
                if(on)u.center("✔",480,y+13,14,MINT);
                u.hit(288,y,205,34,()->chosen=k);
            }
            lines(u,d?"«Ещё идеи» заменит все три варианта. На подбор расходуются токены.":"Можно запросить ещё три идеи. Материалы спишутся при получении.",288,258,205,3,MID,true);
            u.button("Ещё идеи",288,296,77,24,false,true,this::suggest);
            u.button(d?"Извлечь":"Создать",369,296,124,24,true,true,this::make);
            return;
        }
        boolean ready=ready(),waiting=requesting||creating||(!ready&&menu!=null&&menu.blockEntity.getProgress()>0);
        u.center(ready?vanilla()?"ОБЫЧНЫЙ РЕЦЕПТ":"ГОТОВО К ВЫДАЧЕ":waiting?"В РАБОТЕ":"РЕЗУЛЬТАТ",391,60,203,ready?MINT:GOLD);
        u.art("seal",289,68,204,125);
        if(ready){
            drawCell(u,0);
            u.label(name(0),391,187,203,CREAM,1.45f,true);
            if(d){
                u.center("Компонент для алхимии",391,217,200,MINT);
                lines(u,"Выбранный компонент можно использовать в новом рецепте.",292,238,197,2,WHITE,true);
                u.center("Расход при получении  ·  "+count(0)+" шт.",391,275,204,MID);
            }else if(demo!=null&&"Клинок прилива".equals(name(0))){
                int[] x={321,390,458};String[] values={"8","1,6","1 561"},labels={"Урон","Атак/с","Прочность"};
                for(int i=0;i<3;i++){u.center(values[i],x[i],217,61,CREAM);u.center(labels[i],x[i],231,62,MID);}
                u.fill(289,247,203,1,LINE);
                u.center("ПКМ · Отбросить врагов на 4 блока.",391,258,203,WHITE);
                u.center("Перезарядка 6 с",391,274,200,MID);
            }else{
                lines(u,usage(0),289,213,202,4,WHITE,true);
                u.center("Наведи на предмет для подробностей",391,274,201,MID);
            }
            if(!vanilla())u.button("Другие идеи",288,296,86,24,false,true,this::suggest);
            u.button("Забрать ×"+count(0),vanilla()?288:378,296,vanilla()?205:115,24,true,true,this::take);
        }else{
            u.sprite(waiting?24:d?6:5,368,106,46);
            String title=waiting?requesting?"Подбираем идеи…":"Создаём предмет…":any()?d?"Готов к разбору":"Новый рецепт":d?"Ячейка свободна":"Сетка пуста";
            u.label(title,391,192,201,CREAM,1.3f,true);
            String msg=waiting?"Изменение состава сбросит результат.":ghost!=null?"Заполни сетку по схеме. Красная рамка отмечает лишний или неверный предмет.":any()?d?"Выбери один из трёх компонентов. Предмет спишется при получении.":"Запроси три идеи для этой раскладки. Состав и расположение ингредиентов важны.":d?"Добавь предмет из инвентаря.":"Добавь материалы или открой книгу рецептов.";
            lines(u,msg,294,224,193,4,MID,true);
            if(waiting)progress(u);
            if(!any()&&!d&&!waiting)u.button("Выбрать рецепт",288,296,205,24,true,true,this::openBook);
            else u.button(waiting?"Подожди…":d?"Разобрать":"Подобрать идеи",288,296,205,24,true,any()&&!waiting,this::suggest);
        }
    }
    private void progress(Ui u){
        // The table advances by ticks and holds at the last tick until delivery.
        // It is not a percentage of model work or a prediction of completion time.
        int ticks=menu.blockEntity.getProgress(),end=AICraftingTableBlockEntity.RESULT_READY_PROGRESS;
        u.box(296,260,190,10,INK,EDGE);
        if(requesting||creating||ticks<=0){
            int x=298+Math.abs((int)((System.currentTimeMillis()/12)%308)-154);
            u.fill(x,262,32,6,GOLD);
        }else{
            int n=Math.clamp(186*ticks/end,1,185);
            u.fill(298,262,n,6,MINT);
            u.fill(298,262,n,1,0xffcbfff4);
            if(ticks>=end-1)u.center("Ждём результат от сервера",391,276,196,MID);
        }
    }
    private void instructions(Ui u){
        u.block();u.g.pose().pushPose();u.g.pose().translate(0,0,350);
        u.fill(2,4,508,326,0xc0060d17);u.box(96,74,320,186,INK,GOLD);u.title(TITLES[mode],111,90,281,CREAM);
        lines(u,switch(mode){
            case 0->"Собери рецепт в сетке или выбери его в книге. Для новой раскладки запроси идеи, выбери название и создай предмет. Материалы спишутся при получении.";
            case 1->"Выбери предмет мода и опиши изменение. Пустое поле оставляет выбор механики за ИИ. Во вкладке «Мои заявки» нажми на этап, чтобы увидеть его журнал.";
            default->"Выбери предмет и запроси разбор. Можно забрать один из трёх компонентов. До получения результата исходный предмет остаётся в ячейке.";
        },111,115,289,5,WHITE,false);
        String hint=demo!=null?"Демонстрация. Изменения не сохраняются и не отправляются на сервер.":mode==1?"Наведи на красный крестик в полосе этапов, чтобы узнать причину остановки.":"Используй обычные действия с ячейками. Shift + клик быстро перемещает стопку.";
        lines(u,hint,111,182,285,3,MINT,false);
        u.button("Понятно",111,225,290,22,true,true,()->help=false);
        u.g.pose().popPose();
    }
    public void draw(GuiGraphics g,int mx,int my,float dt){
        Ui u=ui=new Ui(g,font,mx,my);
        u.art("frame",0,0,512,334);u.art("table_"+mode,17,11,26,26);
        u.label(TITLES[mode],51,17,274,CREAM,1.7f,false);
        if(demo!=null)u.text("ДЕМО",404,21,34,MINT);
        u.button("?",448,15,19,19,false,true,()->help=true);
        u.button("×",474,15,19,19,false,true,close);
        if(!history)left(u);
        if(mode==1)engineer(u,dt);else right(u);
        if(recipes)book.draw(u,menu,id->{demo.recipe(id);choices=null;},this::ghost,()->recipes=false);
        if(help)instructions(u);
        if(demo!=null&&!modal()){
            for(int i=0;i<46;i++){
                Cell c=cell(i);
                if(c!=null&&occupied(i)&&c.contains(mx,my)){
                    int w=font.width(name(i))+14,x=Math.max(2,Math.min(mx+10,509-w)),y=my>303?my-24:my+10;
                    u.box(x,y,w,19,INK,EDGE);u.text(name(i),x+7,y+6,w-12,CREAM);break;
                }
            }
        }
        if(!help&&!recipes&&System.currentTimeMillis()<noticeUntil){
            int w=Math.min(376,font.width(notice)+18);
            g.pose().pushPose();g.pose().translate(0,0,360);
            u.box(256-w/2,13,w,23,INK,MINT);u.center(notice,256,21,w-12,MINT);g.pose().popPose();
        }
    }
    private boolean editing(){return mode==1&&!modal()&&edit.isFocused();}
    public boolean click(double x,double y,int b){
        if(mode==1&&!modal()){
            edit.setFocused(edit.mouseClicked(x,y,b));
            if(edit.isFocused())return true;
        }
        if((b==0||b==1&&recipes)&&ui!=null&&ui.click(x,y))return true;
        return modal();
    }
    public boolean drag(double x,double y,int b,double dx,double dy){
        if(!editing())return false;
        edit.mouseDragged(x,y,b,dx,dy);return true;
    }
    public boolean release(double x,double y,int b){
        return editing()&&edit.mouseReleased(x,y,b);
    }
    public boolean scroll(double x,double y,double dx,double dy){
        return mode==1&&!modal()&&edit.isMouseOver(x,y)&&edit.mouseScrolled(x,y,dx,dy);
    }
    public boolean key(int key,int scan,int mods){
        if(key==256){
            if(help){help=false;return true;}
            if(recipes){recipes=false;return true;}
            if(history){if(!journal.escape())history=false;return true;}
            if(editing()){edit.setFocused(false);return true;}
            return false;
        }
        if(editing()){edit.keyPressed(key,scan,mods);return true;}
        return false;
    }
    public boolean typed(char ch,int mods){return editing()&&edit.charTyped(ch,mods);}
}
