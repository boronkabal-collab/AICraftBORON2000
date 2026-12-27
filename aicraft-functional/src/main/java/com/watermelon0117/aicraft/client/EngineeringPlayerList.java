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
 private static final int MARGIN=10, HEADER=26, ROW=25, FOOTER=20;
 private int firstRow;
 private double wheelRemainder;
 public static JsonArray ownJobs=new JsonArray();public static int jobPage,jobTotal;
 private static JsonArray entries=new JsonArray();private static Object connection;
 private record Hit(int x,int y,String id){}
 private final java.util.List<Hit> hits=new java.util.ArrayList<>();
 private static String requestedId;
 private static Object requestedConnection;
 private static boolean canInspect;
 private static boolean inspector(){return canInspect;}
 private EngineeringPlayerList(){super(Component.literal("Игроки · Инженерный стол"));}
 public static void receive(JsonObject data){
  canInspect=data.has("can_inspect")&&data.get("can_inspect").getAsBoolean();
  entries=data.getAsJsonArray("entries");
  boolean history=data.has("journal_jobs")&&data.get("journal_jobs").isJsonArray();
  String jobs=history?"journal_jobs":"own_jobs",page=history?"journal_page":"job_page",total=history?"journal_total":"job_total";
  ownJobs=data.has(jobs)?data.getAsJsonArray(jobs):new JsonArray();
  jobPage=data.has(page)?Math.max(0,data.get(page).getAsInt()):0;
  jobTotal=data.has(total)?Math.max(0,data.get(total).getAsInt()):0;
 }
 @SubscribeEvent public static void tick(ClientTickEvent.Post event){
  var mc=Minecraft.getInstance();if(connection!=mc.getConnection()){connection=mc.getConnection();canInspect=false;requestedId=null;requestedConnection=null;entries=new JsonArray();ownJobs=new JsonArray();jobPage=0;jobTotal=0;}
  if(mc.level!=null&&mc.screen==null&&mc.options.keyPlayerList.isDown())mc.setScreen(new EngineeringPlayerList());
 }
 @Override public boolean isPauseScreen(){return false;}
 @Override public boolean keyReleased(int key,int scan,int mods){if(minecraft.options.keyPlayerList.matches(key,scan)){onClose();return true;}return super.keyReleased(key,scan,mods);}
 private int visibleRows(){return Math.max(1,(height-2*MARGIN-HEADER-FOOTER)/ROW);}
 private void clampScroll(int total){
  int last=Math.max(0,total-visibleRows());
  firstRow=Math.clamp(firstRow,0,last);
  if((firstRow==0&&wheelRemainder>0)||(firstRow==last&&wheelRemainder<0))wheelRemainder=0;
 }
 @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
  // This screen owns wheel input until Tab is released. Consume it even at the ends.
  if(minecraft.getConnection()==null||!Double.isFinite(vertical)||vertical==0)return true;
  int total=minecraft.getConnection().getOnlinePlayers().size();
  if(wheelRemainder*vertical<0)wheelRemainder=0;
  wheelRemainder+=Math.clamp(vertical,-(double)total,(double)total);
  int steps=(int)wheelRemainder;
  wheelRemainder-=steps;
  firstRow-=steps;
  clampScroll(total);
  if(steps!=0)hits.clear();
  return true;
 }
 @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
  if(minecraft.getConnection()==null){onClose();return;}
  hits.clear();
  var players=minecraft.getConnection().getOnlinePlayers().stream()
    .sorted(java.util.Comparator.comparing(p->p.getProfile().getName(),String.CASE_INSENSITIVE_ORDER)).toList();
  int total=players.size(),rows=Math.min(total,visibleRows());
  clampScroll(total);
  int panelWidth=Math.min(316,width-8),x=(width-panelWidth)/2+8,right=x+panelWidth-16;
  int top=MARGIN+HEADER,bottom=top+rows*ROW,itemsX=right-118;
  g.fill(x-8,MARGIN,right+8,bottom+FOOTER,0xd0202028);
  String range=rows<total?(firstRow+1)+"–"+(firstRow+rows)+" / "+total:Integer.toString(total);
  int rangeX=right-font.width(range);
  g.drawString(font,font.plainSubstrByWidth(title.getString(),Math.max(0,rangeX-x-8)),x,MARGIN+8,0xffffff);
  g.drawString(font,range,rangeX,MARGIN+8,0xb6c4d6);
  if(rows<total){
   int track=bottom-top,thumb=Math.max(9,track*rows/total);
   int start=top+(track-thumb)*firstRow/(total-rows);
   g.fill(right,top,right+3,bottom,0xff424857);
   g.fill(right,start,right+3,start+thumb,0xffb6c4d6);
  }
  ItemStack hovered=ItemStack.EMPTY;String tooltip="";
  for(int row=0;row<rows;row++){
   var player=players.get(firstRow+row);
   int y=top+row*ROW;
   g.drawString(font,font.plainSubstrByWidth(player.getProfile().getName(),Math.max(0,itemsX-x-4)),x,y+4,0xffffff);
   int n=0;
   for(var raw:entries){var e=raw.getAsJsonObject();if(!e.get("owner").getAsString().equals(player.getProfile().getId().toString()))continue;
    try{ItemStack stack=ItemStack.parse(minecraft.level.registryAccess(),TagParser.parseTag(e.get("stack").getAsString())).orElse(ItemStack.EMPTY);
     int ix=itemsX+n*55;if(inspector()&&e.has("request_id"))hits.add(new Hit(ix,y,e.get("request_id").getAsString()));g.renderItem(stack,ix,y);g.drawString(font,e.get("progress").getAsInt()+"%",ix+18,y+5,0xaaffaa);
     if(mouseX>=ix&&mouseX<ix+50&&mouseY>=y&&mouseY<y+19){hovered=stack;tooltip=e.get("name").getAsString()+" · "+e.get("progress").getAsInt()+"% (этап)"+(inspector()?" · Нажми: текст заявки":"");}
     n++;if(n==2)break;
    }catch(Exception ignored){}
   }
  }
  String hint=(rows<total?"Листай колёсиком · ":"")+"Прогресс этапа · Отпусти "+minecraft.options.keyPlayerList.getTranslatedKeyMessage().getString();
  g.drawCenteredString(font,font.plainSubstrByWidth(hint,Math.max(0,right-x)),width/2,bottom+4,0xbbbbbb);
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
