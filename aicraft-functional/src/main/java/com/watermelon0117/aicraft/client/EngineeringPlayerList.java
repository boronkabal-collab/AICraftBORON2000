package com.watermelon0117.aicraft.client;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.TagParser;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Hold Tab for public item activity; mouse is available for icon tooltips. */
@EventBusSubscriber(modid="aicraft",value=Dist.CLIENT)
public final class EngineeringPlayerList extends Screen {
 public static JsonArray ownJobs=new JsonArray();public static int jobPage,jobTotal;
 private static JsonArray entries=new JsonArray();private static Object connection;
 private record Hit(int x,int y,String id){}
 private final java.util.List<Hit> hits=new java.util.ArrayList<>();
 private static String requestedId;
 private static Object requestedConnection;
 private static boolean canInspect;
 private static boolean inspector(){return canInspect;}
 private EngineeringPlayerList(){super(Component.literal("Игроки · Инженерный стол"));}
 public static void receive(JsonObject data){canInspect=data.has("can_inspect")&&data.get("can_inspect").getAsBoolean();entries=data.getAsJsonArray("entries");ownJobs=data.has("own_jobs")?data.getAsJsonArray("own_jobs"):new JsonArray();jobPage=data.has("job_page")?data.get("job_page").getAsInt():0;jobTotal=data.has("job_total")?data.get("job_total").getAsInt():0;}
 @SubscribeEvent public static void tick(ClientTickEvent.Post event){
  var mc=Minecraft.getInstance();if(connection!=mc.getConnection()){connection=mc.getConnection();canInspect=false;entries=new JsonArray();ownJobs=new JsonArray();jobPage=0;jobTotal=0;}
  if(mc.level!=null&&mc.screen==null&&mc.options.keyPlayerList.isDown())mc.setScreen(new EngineeringPlayerList());
 }
 @Override public boolean isPauseScreen(){return false;}
 @Override public boolean keyReleased(int key,int scan,int mods){if(minecraft.options.keyPlayerList.matches(key,scan)){onClose();return true;}return super.keyReleased(key,scan,mods);}
 @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
  if(minecraft.getConnection()==null){onClose();return;}
  hits.clear();
  int x=(width-300)/2,y=18;
  g.fill(x-8,y-7,x+308,Math.min(height-5,y+38+minecraft.getConnection().getOnlinePlayers().size()*25),0xd0202028);
  g.drawString(font,title,x,y,0xffffff);y+=20;
  ItemStack hovered=ItemStack.EMPTY;String tooltip="";
  for(var player:minecraft.getConnection().getOnlinePlayers()){
   if(y>height-35)break;
   g.drawString(font,player.getProfile().getName(),x,y+4,0xffffff);
   int n=0;
   for(var raw:entries){var e=raw.getAsJsonObject();if(!e.get("owner").getAsString().equals(player.getProfile().getId().toString()))continue;
    try{ItemStack stack=ItemStack.parse(minecraft.level.registryAccess(),TagParser.parseTag(e.get("stack").getAsString())).orElse(ItemStack.EMPTY);
     int ix=x+180+n*55;if(inspector()&&e.has("request_id"))hits.add(new Hit(ix,y,e.get("request_id").getAsString()));g.renderItem(stack,ix,y);g.drawString(font,e.get("progress").getAsInt()+"%",ix+18,y+5,0xaaffaa);
     if(mouseX>=ix&&mouseX<ix+50&&mouseY>=y&&mouseY<y+19){hovered=stack;tooltip=e.get("name").getAsString()+" · "+e.get("progress").getAsInt()+"% (этап)"+(inspector()?" · Нажми: текст заявки":"");}
     n++;if(n==2)break;
    }catch(Exception ignored){}
   }y+=25;
  }
  g.drawCenteredString(font,"Процент этапа, не точный прогресс модели · отпусти Tab, чтобы закрыть",width/2,Math.min(height-14,y+7),0xbbbbbb);
  if(!tooltip.isEmpty())g.renderTooltip(font,Component.literal(tooltip),mouseX,mouseY);
 }
 @Override public boolean mouseClicked(double x,double y,int button){
  if(button==0&&inspector())for(var h:hits)if(x>=h.x&&x<h.x+50&&y>=h.y&&y<h.y+19){
   requestedId=h.id;requestedConnection=minecraft.getConnection();var q=new JsonObject();q.addProperty("request_id",h.id);
   com.watermelon0117.aicraft.network.PacketHandler.sendToServer(new com.watermelon0117.aicraft.network.DynamicWirePacket("inspect_request",q.toString()));return true;
  }
  return super.mouseClicked(x,y,button);
 }
 public static void showRequestText(JsonObject data){
  var mc=Minecraft.getInstance();
  if(!inspector()||mc.getConnection()!=requestedConnection||requestedId==null||!requestedId.equals(data.get("request_id").getAsString()))return;
  requestedId=null;mc.setScreen(new RequestTextScreen(data));
 }
 private static final class RequestTextScreen extends Screen {
  private final String text,owner;private int scroll;
  RequestTextScreen(JsonObject data){super(Component.literal(data.get("name").getAsString()));owner=data.get("owner").getAsString();text=data.get("text").getAsString().isBlank()?"Пожелание не указано: агент придумывает механику самостоятельно.":data.get("text").getAsString();}
  @Override protected void init(){addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("Назад к игрокам"),b->onClose()).bounds(width/2-85,height-28,170,20).build());}
  @Override public void onClose(){minecraft.setScreen(new EngineeringPlayerList());}
  @Override public boolean isPauseScreen(){return false;}
  @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){scroll=Math.max(0,scroll-(int)(vertical*3));return true;}
  @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){
   // Screen.render invokes this before widgets: never blur foreground request text.
   g.fill(0,0,width,height,0xff202028);
  }
  @Override public void render(GuiGraphics g,int x,int y,float partial){
   super.render(g,x,y,partial);
   int left=Math.max(12,(width-560)/2),w=Math.min(560,width-24);
   g.drawString(font,font.plainSubstrByWidth(title.getString(),w),left,14,0xffffff);
   String name=owner;
   if(minecraft.getConnection()!=null)for(var p:minecraft.getConnection().getOnlinePlayers())if(p.getProfile().getId().toString().equals(owner)){name=p.getProfile().getName();break;}
   g.drawString(font,"Автор: "+name,left,28,0xbbbbbb);
   var lines=font.split(Component.literal(text),w-12);int visible=Math.max(1,(height-92)/11);scroll=Math.min(scroll,Math.max(0,lines.size()-visible));
   g.enableScissor(left,44,left+w,height-40);
   for(int i=scroll;i<Math.min(lines.size(),scroll+visible);i++)g.drawString(font,lines.get(i),left+6,46+(i-scroll)*11,0xffffff);
   g.disableScissor();
  }
 }

}
