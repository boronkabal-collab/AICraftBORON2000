package aicraft.dynamic;

import com.google.gson.JsonObject;
import com.watermelon0117.aicraft.dynamic.client.ClientModuleScope;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** No menu/focus/held-stack gate. Capture callback executes on the render thread. */
public final class SharedClientTestSession {
    public interface Capture { SharedRuntimeUpload capture(String runId) throws Exception; }
    private final ClientModuleScope scope;
    private final String request,version,owner;
    private final Capture capture;
    private SharedRuntimeUpload upload;
    private String run;
    private JsonObject failure;
    private boolean pending,terminal;
    private long lastSend;
    public SharedClientTestSession(ClientModuleScope scope,String request,String version,String owner,Capture capture) {
        this.scope=scope;this.request=request;this.version=version;this.owner=owner;this.capture=capture;
        if (!FixtureContext.enabled(request,version)) return;
        scope.listen(RenderFrameEvent.Post.class,event->tick());
        scope.every(10,this::tick); // Also progresses while the window emits no rendered frames.
    }
    private JsonObject packet() {
        JsonObject p=new JsonObject();p.addProperty("request_id",request);p.addProperty("version",version);
        p.addProperty("client_pid",ProcessHandle.current().pid());if(run!=null)p.addProperty("run_id",run);return p;
    }
    public boolean receive(String channel,JsonObject data) {
        if (!FixtureContext.enabled(request,version)) return channel.startsWith("test_");
        if (!request.equals(str(data,"request_id")) || !version.equals(str(data,"version"))) return false;
        if (channel.equals("test_completed")) { terminal=true;return true; }
        if (channel.equals("test_start")) {
            String candidate=str(data,"run_id");if(candidate.isBlank()||terminal)return true;
            if(run!=null&&!run.equals(candidate))return true;
            if(run==null){run=candidate;pending=true;}
            scope.sendToServer("test_started",packet());return true;
        }
        if(upload!=null){upload.receive(channel,data);if(upload.acknowledged())terminal=true;}
        return false;
    }
    private void tick() {
        if(terminal||!scope.isActive()||scope.minecraft().player==null||scope.minecraft().level==null)return;
        if(!owner.equals(scope.minecraft().player.getStringUUID()))return;
        if(pending){
            pending=false;
            try { upload=capture.capture(run);if(upload==null)throw new IllegalStateException("Capture returned no upload"); }
            catch(Exception|LinkageError|AssertionError e){fail(e);}
        }
        if(upload!=null){try {upload.tick(scope);if(upload.timedOut()) {upload=null;fail(new IllegalStateException("Frame upload timed out"),"delivery");}} catch(Exception|LinkageError|AssertionError e){upload=null;fail(e,"delivery");} }
        long now=System.nanoTime();if(now-lastSend<1_000_000_000L)return;lastSend=now;
        if(failure!=null)scope.sendToServer("test_failed",failure);
        else if(run==null)scope.sendToServer("test_ready",packet());
        else {JsonObject p=packet();p.addProperty("stage",upload==null?"capturing":"uploading");scope.sendToServer("test_status",p);}
    }
    private void fail(Throwable e) {fail(e,"test");}
    private void fail(Throwable e,String kind) {failure=packet();failure.addProperty("failure_kind",kind);failure.addProperty("error",e.toString());failure.addProperty("stage","failed");}
    private static String str(JsonObject p,String k){return p.has(k)&&p.get(k).isJsonPrimitive()?p.get(k).getAsString():"";}
}
