package aicraft.dynamic;

import com.google.gson.*;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
import com.watermelon0117.aicraft.nativecode.NativeContext;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Report plumbing only: the independent fixture supplies real live measurements.
 * Companion QuickInputClient is compiled for the first-draft input path. */
public final class QuickGameplayProbe {
 private final ModuleScope scope;
 private final String request,version;
 private final Path job;
 private JsonObject report;
 private boolean terminal;
 public QuickGameplayProbe(ModuleScope scope,String request,String version){
  this.scope=scope;this.request=request;this.version=version;
  job=Path.of("/opt/aicraft-engineer/build/engineering-agent/jobs",request);
 }
 public boolean active(){return FixtureContext.enabled(request,version);}
 private JsonObject report(){
  if(!active())throw new IllegalStateException("Not the active bot scenario");
  if(report==null)report=FixtureSupport.beginReport(scope,request,version);
  return report;
 }
 /** Invoke after a real production input handler accepted an effect, never from fixture setup. */
 public void acted(NativeContext c){
  if(!active()||c.player()==null||!FixtureContext.actorUuid().equals(c.player().getStringUUID()))return;
  if(c.level()==null||!scope.owns(c.stack()))throw new IllegalStateException("Wrong production action target");
  try{
   var r=report();var actions=r.has("action_results")?r.getAsJsonArray("action_results"):new JsonArray();
   var action=new JsonObject();action.addProperty("action_id","production-"+actions.size());
   action.addProperty("level","SERVER_HANDLER");action.addProperty("handler_acted",true);action.addProperty("event",c.event());
   var jar=Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
   action.addProperty("jar_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar))));
   actions.add(action);r.add("action_results",actions);
  }catch(Exception error){throw new IllegalStateException(error);}
 }
 /** Start fixture measurements after a real production handler accepted input, not onLoad. */
 public boolean actionObserved(){return active()&&report!=null&&report.has("action_results")&&!report.getAsJsonArray("action_results").isEmpty();}
 public void afterAcceptedAction(int timeoutTicks,int delayTicks,Runnable measuredChecks){
  if(!active())return;
  if(timeoutTicks<1||timeoutTicks>1200||delayTicks<0||delayTicks>1200)throw new IllegalArgumentException("Bounded fixture timings required");
  final int[] elapsed={0};final boolean[] scheduled={false};
  scope.every(1,()->{
   if(scheduled[0]||terminal||!active())return;
   if(actionObserved()){scheduled[0]=true;scope.later(delayTicks,measuredChecks);}
   else if(FixtureContext.actionAllowed()&&++elapsed[0]>=timeoutTicks){scheduled[0]=true;fail(new IllegalStateException("No accepted production action before fixture measurement deadline"));}
  });
 }
 public void measure(String id,boolean actual){measure(id,new JsonPrimitive(actual));}
 public void measure(String id,Number actual){measure(id,new JsonPrimitive(actual));}
 public void measure(String id,String actual){measure(id,new JsonPrimitive(actual));}
 private void measure(String id,JsonElement actual){if(active()&&!terminal)ReportBuilder.measure(report(),id,actual);}
 public void finish(){write(null);}
 public void fail(Throwable error){write(error);}
 private void write(Throwable error){
  if(!active()||terminal)return;
  try{
   var r=report();
   r.getAsJsonArray("checks").add("Measured live production gameplay; predicates evaluated by server-owned gate");
   var plan=JsonParser.parseString(Files.readString(job.resolve("prd.json"))).getAsJsonObject();
   r.addProperty("prd_fingerprint",plan.get("request_fingerprint").getAsString());
   var rows=new JsonArray();
   for(var req:plan.getAsJsonArray("original_requirements")){
    var q=req.getAsJsonObject();var row=new JsonObject();row.add("id",q.get("id"));row.add("text",q.get("text"));
    row.addProperty("status","awaiting_client");var evidence=new JsonArray();
    if(r.has("action_results"))for(var a:r.getAsJsonArray("action_results")){
     var link=new JsonObject();link.addProperty("method","integration_action");link.add("action_id",a.getAsJsonObject().get("action_id"));evidence.add(link);
    }
    row.add("evidence",evidence);rows.add(row);
   }
   r.add("requirement_results",rows);
   FixtureSupport.report(job,r,error);terminal=true;
  }catch(Exception e){throw new IllegalStateException("[report] Quick gameplay report failed",e);}
 }
}
