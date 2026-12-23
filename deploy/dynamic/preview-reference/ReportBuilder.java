package aicraft.dynamic;

import com.google.gson.*;
import java.util.*;

/** Report structure only. Callers must supply measurements from actual gameplay. */
public final class ReportBuilder {
 private ReportBuilder() {}
 public static JsonObject server(String request, String target, String version) {
  JsonObject r = base(request, target, version);
  r.addProperty("server_pid", ProcessHandle.current().pid());
  return r;
 }
 public static JsonObject runtime(String request, String target, String version, UUID player,
                                  JsonObject renderContract) {
  JsonObject r = base(request, target, version);
  r.addProperty("client_pid", ProcessHandle.current().pid());
  r.addProperty("player_uuid", Objects.requireNonNull(player).toString());
  r.addProperty("mode", "gameplay");
  r.add("render_contract", Objects.requireNonNull(renderContract).deepCopy());
  r.add("frames", new JsonArray());
  return r;
 }
 private static JsonObject base(String request, String target, String version) {
  if (request == null || !request.matches("[0-9a-f]{24}") || target == null || target.isBlank()
      || version == null || !version.matches("[A-Za-z0-9._-]{1,80}"))
   throw new IllegalArgumentException("Invalid report identity");
  JsonObject r = new JsonObject();
  r.addProperty("request_id", request); r.addProperty("target_key", target);
  r.addProperty("version", version); r.addProperty("status", "not_run");
  r.add("checks", new JsonArray()); r.add("assertion_results", new JsonArray());
  r.add("limitations", new JsonArray());
  return r;
 }
 public static void measure(JsonObject r, String id, JsonElement actual) {
  if (id == null || id.isBlank() || actual == null || actual.isJsonNull())
   throw new IllegalArgumentException("Measurement needs id and actual value");
  if (actual.isJsonPrimitive() && actual.getAsJsonPrimitive().isNumber()
      && !Double.isFinite(actual.getAsDouble())) throw new IllegalArgumentException("Nonfinite measurement");
  for (JsonElement e : r.getAsJsonArray("assertion_results"))
   if (id.equals(e.getAsJsonObject().get("id").getAsString()))
    throw new IllegalArgumentException("Duplicate measurement: " + id);
  JsonObject a = new JsonObject(); a.addProperty("id", id); a.add("actual", actual.deepCopy());
  r.getAsJsonArray("assertion_results").add(a);
 }
 public static JsonObject captured(JsonObject r) {
  if (!r.has("frames") || r.getAsJsonArray("frames").isEmpty())
   throw new IllegalStateException("[report] No actual visual frames captured");
  // Passed here means capture completed, never a visual-quality verdict.
  r.addProperty("visual_assessment", "pending_agent");
  r.addProperty("status", "passed");
  return r.deepCopy();
 }
 public static void optionalNote(JsonObject r, String text) { limitation(r, "optional_limitations", text); }
 public static void missingMandatory(JsonObject r, String text) {
  limitation(r, "missing_mandatory", text); r.addProperty("status", "failed");
 }
 private static void limitation(JsonObject r, String kind, String text) {
  if (text == null || text.isBlank()) throw new IllegalArgumentException("Empty limitation");
  JsonObject note = new JsonObject(); note.addProperty("kind", kind); note.addProperty("text", text);
  r.getAsJsonArray("limitations").add(note);
 }
 public static JsonObject finish(JsonObject r, Throwable error) {
  if (error != null) { r.addProperty("error", error.toString()); r.addProperty("status", "failed"); }
  else if (!"failed".equals(r.get("status").getAsString())) {
   if (r.getAsJsonArray("checks").isEmpty() || r.getAsJsonArray("assertion_results").isEmpty())
    throw new IllegalStateException("[report] No executed checks or measured assertion_results");
   r.addProperty("status", "passed");
  }
  return r.deepCopy();
 }
}
