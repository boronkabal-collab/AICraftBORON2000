package com.watermelon0117.aicraft.dynamic.client;
import com.google.gson.JsonObject;
/** Eligibility is derived from the exact loaded artifact, never from per-frame disk scans. */
final class CaptureEligibility {
 private CaptureEligibility(){}
 static boolean matches(JsonObject manifest,String owner,String request,String version){
  return manifest!=null && owner!=null && !owner.isEmpty()
   && equal(manifest,"requester_uuid",owner) && equal(manifest,"request_id",request)
   && equal(manifest,"version",version);
 }
 private static boolean equal(JsonObject m,String key,String value){
  return value!=null && m.has(key) && m.get(key).isJsonPrimitive()
   && m.get(key).getAsJsonPrimitive().isString() && value.equals(m.get(key).getAsString());
 }
}
