package aicraft.dynamic;

import com.google.gson.JsonObject;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
import net.minecraft.server.level.ServerPlayer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/** Owner-authenticated, idempotent test startup. Delegate receive before runtime evidence. */
public final class SharedTestSession {
    private final ModuleScope scope;
    private final String request, version, owner, run = UUID.randomUUID().toString();
    private final Path job;
    private boolean started, terminal;
    private long lastStart;
    public SharedTestSession(ModuleScope scope, String request, String version, String owner, Path job) {
        if (!version.matches("[A-Za-z0-9._-]+")) throw new IllegalArgumentException("Invalid version");
        this.scope=scope;this.request=request;this.version=version;this.owner=owner;this.job=job;
        if (!FixtureContext.enabled(request,version)) return;
        try {Files.createDirectories(job);Path probe=Files.createTempFile(job,".test-write-probe-",".tmp");Files.delete(probe);}
        catch(java.io.IOException e){throw new IllegalStateException("[delivery] Runtime evidence directory is not writable: "+job,e);}
        terminal=Files.exists(job.resolve("client-runtime-"+version+".json"));
    }
    public boolean receive(ServerPlayer player, String channel, JsonObject data) throws Exception {
        if (!FixtureContext.enabled(request,version)) return channel.startsWith("test_");
        if (!channel.startsWith("test_")) return false;
        if (!player.getStringUUID().equals(owner) || !request.equals(str(data,"request_id")) || !version.equals(str(data,"version"))) return true;
        if (channel.equals("test_ready")) {
            terminal=terminal||Files.exists(job.resolve("client-runtime-"+version+".json"));
            if (terminal) { scope.sendClient(player,"test_completed",packet()); return true; }
            long now=System.nanoTime();
            if (lastStart==0 || now-lastStart>1_000_000_000L) {
                lastStart=now;scope.sendClient(player,"test_start",packet());
            }
            return true;
        }
        if (!run.equals(str(data,"run_id"))) return true;
        if (channel.equals("test_started")) { started=true;status(player,data,"capturing"); }
        else if (channel.equals("test_status")) status(player,data,"capturing");
        else if (channel.equals("test_failed")) {
            JsonObject report=data.deepCopy();stamp(player,report);report.addProperty("mode","gameplay");
            report.addProperty("status","failed");String kind=str(data,"failure_kind");report.addProperty("failure_kind",java.util.Set.of("test","delivery","report","item").contains(kind)?kind:"test");
            atomic(job.resolve("client-runtime-"+version+".json"),report);terminal=true;
            scope.sendClient(player,"test_completed",packet());
        }
        return true;
    }
    private JsonObject packet() { JsonObject p=new JsonObject();p.addProperty("request_id",request);p.addProperty("version",version);p.addProperty("run_id",run);return p; }
    private void stamp(ServerPlayer player,JsonObject p) throws Exception {
        p.addProperty("request_id",request);p.addProperty("version",version);p.addProperty("target_key",scope.targetKey());
        p.addProperty("player_uuid",player.getStringUUID());p.addProperty("run_id",run);
        Path jar=Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar))));
        p.addProperty("received_at",java.time.Instant.now().toString());
    }
    private void status(ServerPlayer player,JsonObject p,String fallback) throws Exception {
        JsonObject status=p.deepCopy();stamp(player,status);
        if (!status.has("stage")) status.addProperty("stage",fallback);
        atomic(job.resolve("client-test-status-"+version+".json"),status);
    }
    private static void atomic(Path path,JsonObject value) throws Exception {
        Files.createDirectories(path.getParent());Path temp=path.resolveSibling(path.getFileName()+".tmp");
        Files.writeString(temp,value.toString());Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);
    }
    private static String str(JsonObject p,String k) {return p.has(k)&&p.get(k).isJsonPrimitive()?p.get(k).getAsString():"";}
}
