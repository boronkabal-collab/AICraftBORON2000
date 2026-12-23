package aicraft.dynamic;
import com.google.gson.*;
import java.nio.file.*;
import java.util.UUID;
/** Run-scoped activation; never turn on global fixture mode in production. */
public final class FixtureContext {
 private FixtureContext(){}
 public static final String ACTOR=UUID.nameUUIDFromBytes("OfflinePlayer:AICraftTestBot".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
 private static String actor=ACTOR;
 public static void bindActor(String id){actor=UUID.fromString(id).toString();at=0;}
 public static Path planPath(){return actor.equals(ACTOR)?Path.of(System.getProperty("aicraft.test.plan","fixture-plan.json")):Path.of("fixture-plans",actor+".json");}
 public static JsonObject currentPlan(){return plan().deepCopy();}
 private static long at;private static JsonObject plan=new JsonObject();
 private static synchronized JsonObject plan(){
  long now=System.nanoTime();if(now-at<250_000_000L)return plan;at=now;
  try{Path p=planPath();if(Files.size(p)>1048576)throw new IllegalArgumentException();plan=JsonParser.parseString(Files.readString(p)).getAsJsonObject();}catch(Exception e){plan=new JsonObject();}
  return plan;
 }
 public static boolean active(){var p=plan();return p.has("main_server")&&p.get("main_server").getAsBoolean()&&p.has("player_uuid")&&actor.equals(p.get("player_uuid").getAsString())&&(!p.has("idle")||!p.get("idle").getAsBoolean());}
 public static boolean enabled(String request,String version){var p=plan();return active()&&p.has("request_id")&&request.equals(p.get("request_id").getAsString())&&p.has("version")&&version.equals(p.get("version").getAsString());}
 public static String actorUuid(){return actor;}
 public static boolean actionAllowed(){var p=plan();return active()&&p.has("allow_action")&&p.get("allow_action").getAsBoolean();}
}
