package aicraft.dynamic;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.watermelon0117.aicraft.dynamic.client.ClientModuleScope;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** One bounded capture batch per module test. Call tick on the client thread. */
public final class SharedRuntimeUpload {
    private final List<JsonObject> chunks = new ArrayList<>();
    private final JsonObject report;
    private int cursor;
    private int cooldown;
    private int rounds;
    private boolean done;

    public SharedRuntimeUpload(JsonObject metadata, List<byte[]> frames) {
        report = metadata.deepCopy();
        validateMetadata(report);
        JsonArray descriptions = report.getAsJsonArray("frames");
        if (frames.size() > 12 || descriptions.size() != frames.size())
            throw new IllegalArgumentException("Invalid frame count");
        for (int index = 0; index < frames.size(); index++) {
            byte[] png = frames.get(index);
            if (png.length < 100 || png.length > 400000)
                throw new IllegalArgumentException("Invalid frame size");
            String encoded = Base64.getEncoder().encodeToString(png);
            int total = (encoded.length() + 7999) / 8000;
            JsonObject description = descriptions.get(index).getAsJsonObject();
            description.addProperty("frame", index);
            description.addProperty("total", total);
            description.add("render_contract", report.get("render_contract"));
            try {
                description.addProperty("sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
            } catch (NoSuchAlgorithmException error) {
                throw new IllegalStateException(error);
            }
            for (int part = 0; part < total; part++) {
                JsonObject chunk = new JsonObject();
                chunk.add("request_id", report.get("request_id"));
                chunk.add("version", report.get("version"));
                chunk.addProperty("frame", index);
                chunk.addProperty("part", part);
                chunk.addProperty("total", total);
                chunk.addProperty("png", encoded.substring(part * 8000, Math.min(encoded.length(), (part + 1) * 8000)));
                requirePacketSize(chunk);
                chunks.add(chunk);
            }
        }
        requirePacketSize(report);
    }

    /** Fail before enqueueing any chunks; phases are derived from actual capture metadata. */
    public static void validateMetadata(JsonObject report) {
        List<String> errors = new ArrayList<>();
        for (String key : List.of("request_id", "version", "mode", "status", "client_pid", "player_uuid", "checks", "assertion_results"))
            if (!report.has(key) || report.get(key).isJsonNull()) errors.add("missing " + key);
        JsonObject contract = report.has("render_contract") && report.get("render_contract").isJsonObject()
                ? report.getAsJsonObject("render_contract") : new JsonObject();
        for (String key : List.of("render_type", "render_path", "state_source", "renderer", "world_scale", "capture_target"))
            if (!contract.has(key) || contract.get(key).isJsonNull()) errors.add("missing render_contract." + key);
        JsonArray phases = new JsonArray();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        if (!report.has("frames") || !report.get("frames").isJsonArray() || report.getAsJsonArray("frames").isEmpty()) {
            errors.add("missing nonempty frames");
        } else for (var frame : report.getAsJsonArray("frames")) {
            if (!frame.isJsonObject()) { errors.add("frame must be object"); continue; }
            JsonObject f = frame.getAsJsonObject();
            for (String key : List.of("phase", "state_id", "elapsed_ticks"))
                if (!f.has(key) || f.get(key).isJsonNull()) errors.add("missing frame." + key);
            if (f.has("phase") && f.get("phase").isJsonPrimitive()) {
                String phase = f.get("phase").getAsString();
                if (phase.isBlank()) errors.add("empty frame.phase");
                else if (seen.add(phase)) phases.add(phase);
            }
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException("[report] Runtime metadata invalid: " + String.join("; ", errors)
                + ". Fix report/fixture metadata; preserve mechanic. Do not invent unmeasured state.");
        report.add("phases", phases);
    }

    private static void requirePacketSize(JsonObject packet) {
        if (packet.toString().length() > 16384)
            throw new IllegalArgumentException("Runtime packet exceeds protocol limit");
    }

    public void tick(ClientModuleScope scope) {
        if (done || cooldown-- > 0 || rounds >= 3) return;
        if (cursor < chunks.size()) {
            scope.sendToServer("rt_frame", chunks.get(cursor++));
            return;
        }
        scope.sendToServer("rt_meta", report);
        cursor = 0;
        rounds++;
        cooldown = 100;
    }

    public void receive(String channel, JsonObject packet) {
        if ("rt_done".equals(channel)
                && report.get("request_id").equals(packet.get("request_id"))
                && report.get("version").equals(packet.get("version"))) done = true;
    }

    public boolean acknowledged() { return done; }
    public boolean timedOut() { return !done && rounds >= 3 && cooldown <= 0; }
}
