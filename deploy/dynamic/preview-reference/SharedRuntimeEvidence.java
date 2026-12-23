package aicraft.dynamic;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
import net.minecraft.server.level.ServerPlayer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/** Приём клиентского runtime-evidence по частям (SDK: канал<=64, JSON<=16384).
 *  Кадры приходят нумерованными частями (rt_frame), сервер ACKает каждую часть (rt_ack),
 *  финальные метаданные (rt_meta) маленькие и ссылаются на сохранённые файлы, не на base64. */
public final class SharedRuntimeEvidence {
    private final Map<Integer, String[]> parts = new HashMap<>();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public boolean receive(ModuleScope scope, ServerPlayer player, String channel, JsonObject data,
                           Path job, String request, String version, String requester) throws Exception {
        if (!"rt_frame".equals(channel) && !"rt_meta".equals(channel)) return false;
        if (!player.getStringUUID().equals(requester)) return true;
        if (!request.equals(str(data, "request_id")) || !version.equals(str(data, "version"))) return true;
        if ("rt_frame".equals(channel)) {
            receivePart(scope, player, data, request, version);
            return true;
        }
        finalize(scope, player, data, job, request, version);
        return true;
    }

    private void receivePart(ModuleScope scope, ServerPlayer player, JsonObject data,
                             String request, String version) throws Exception {
        int frame = data.get("frame").getAsInt();
        int part = data.get("part").getAsInt();
        int total = data.get("total").getAsInt();
        String chunk = data.get("png").getAsString();
        if (frame < 0 || frame > 11 || total < 1 || total > 70 || part < 0 || part >= total
                || chunk == null || chunk.isEmpty() || chunk.length() > 8000)
            throw new IllegalArgumentException("Invalid runtime chunk frame=" + frame + " part=" + part
                    + " total=" + total + " len=" + (chunk == null ? -1 : chunk.length()));
        String[] arr = parts.computeIfAbsent(frame, k -> new String[total]);
        if (arr.length != total) throw new IllegalArgumentException("Changed chunk count for frame " + frame);
        arr[part] = chunk;
        JsonObject ack = new JsonObject();
        ack.addProperty("request_id", request);
        ack.addProperty("version", version);
        ack.addProperty("frame", frame);
        ack.addProperty("part", part);
        scope.sendClient(player, "rt_ack", ack);
    }

    private void finalize(ModuleScope scope, ServerPlayer player, JsonObject meta, Path job,
                          String request, String version) throws Exception {
        if (!version.matches("[A-Za-z0-9._-]+")) throw new IllegalArgumentException("Invalid version");
        JsonArray frames = meta.has("frames") && meta.get("frames").isJsonArray() ? meta.getAsJsonArray("frames") : new JsonArray();
        if (frames.size() > 12) throw new IllegalArgumentException("Too many frames");
        JsonArray outFrames = new JsonArray();
        JsonArray missingAll = new JsonArray();
        for (int i = 0; i < frames.size(); i++) {
            JsonObject f = frames.get(i).getAsJsonObject();
            int idx = f.get("frame").getAsInt();
            int total = f.get("total").getAsInt();
            if (idx < 0 || idx >= 12 || total < 1 || total > 70) throw new IllegalArgumentException("Invalid frame metadata");
            String[] arr = parts.get(idx);
            boolean complete = arr != null && arr.length == total;
            if (complete) for (String p : arr) if (p == null) { complete = false; break; }
            if (!complete) {
                JsonArray miss = new JsonArray();
                if (arr == null) for (int p = 0; p < total; p++) miss.add(p);
                else for (int p = 0; p < total; p++) if (p >= arr.length || arr[p] == null) miss.add(p);
                JsonObject m = new JsonObject();
                m.addProperty("frame", idx);
                m.add("parts", miss);
                missingAll.add(m);
                continue;
            }
            byte[] png = java.util.Base64.getDecoder().decode(String.join("", arr));
            if (png.length > 400_000 || png.length < 100 || png[0] != (byte) 137 || png[1] != 80
                    || png[2] != 78 || png[3] != 71)
                throw new IllegalArgumentException("Invalid runtime PNG frame " + idx + " len=" + png.length);
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
            String claimed = str(f, "sha256");
            if (claimed != null && !claimed.isBlank() && !claimed.equals(sha))
                throw new IllegalArgumentException("SHA256 mismatch frame " + idx);
            String phase = str(f, "phase");
            String file = "world-frame-" + version + "-" + idx + ".png";
            Files.write(job.resolve(file), png);
            JsonObject of = new JsonObject();
            of.addProperty("phase", phase);
            if (f.has("scenario_id")) of.add("scenario_id", f.get("scenario_id"));
            if (f.has("camera")) of.add("camera", f.get("camera"));
            if (f.has("effect_state")) of.add("effect_state", f.get("effect_state"));
            of.addProperty("state_id", str(f, "state_id"));
            of.addProperty("elapsed_ticks", f.has("elapsed_ticks") ? f.get("elapsed_ticks").getAsLong() : 0);
            of.addProperty("screenshot", file);
            of.addProperty("screenshot_sha256", sha);
            if (f.has("render_contract")) of.add("render_contract", f.get("render_contract"));
            outFrames.add(of);

        }
        if (missingAll.size() > 0) {
            JsonObject miss = new JsonObject();
            miss.addProperty("request_id", request);
            miss.addProperty("version", version);
            miss.add("missing", missingAll);
            scope.sendClient(player, "rt_missing", miss);
            return;
        }
        JsonObject rep = meta.deepCopy();
        rep.remove("frames");
        rep.add("frames", outFrames);
        JsonArray capturedPhases = new JsonArray();
        java.util.Set<String> phaseNames = new java.util.LinkedHashSet<>();
        for (var frame : outFrames) {
            String phase = str(frame.getAsJsonObject(), "phase");
            if (phase == null || phase.isBlank()) throw new IllegalArgumentException("[report] Captured frame.phase is missing");
            if (phaseNames.add(phase)) capturedPhases.add(phase);
        }
        rep.add("phases", capturedPhases);
        stamp(scope, rep, player);
        Files.writeString(job.resolve("client-runtime-" + version + ".json"), gson.toJson(rep));
        JsonObject ack = new JsonObject();
        ack.addProperty("request_id", request);
        ack.addProperty("version", version);
        scope.sendClient(player, "rt_done", ack);
    }

    private void stamp(ModuleScope scope, JsonObject rep, ServerPlayer player) throws Exception {
        Path loadedJar = Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        String jarDigest = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(loadedJar)));
        rep.addProperty("sha256", jarDigest);
        rep.addProperty("target_key", scope.targetKey());
        rep.addProperty("player_uuid", player.getStringUUID());
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    /** Офлайн-валидация: каждый чанк реального кадра в сериализованном виде <=16384 символов. */
    public static boolean validateChunkOffline(JsonObject msg) {
        String s = new Gson().toJson(msg);
        return s.length() <= 16384 && !s.isEmpty();
    }
}
