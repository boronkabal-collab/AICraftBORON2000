package com.watermelon0117.aicraft.gpt.opanai;

import com.google.gson.*;
import com.google.gson.annotations.SerializedName;
import com.watermelon0117.aicraft.gpt.GenerationContext;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;


public final class OpenAIImageClient {
    private final HttpClient http;
    private final Gson gson;

    public OpenAIImageClient() {
        this.http   = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.gson   = new GsonBuilder()
                .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
                .create();
    }

    /* ───────────────────────────────── PUBLIC API ───────────────────────────────── */


    public CompletableFuture<String> generateAsync(String prompt, String size, String background, String moderation, String quality) {
        return generateAsync(prompt,size,background,moderation,quality,com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs.OPENAI_IMAGE_MODEL.get(),"png");
    }

    public CompletableFuture<String> generateAsync(String prompt,String size,String background,String moderation,String quality,String model,String format) {
        return generateAsync(prompt, size, background, moderation, quality, model, format, null);
    }
    public CompletableFuture<String> generateAsync(String prompt, String size, String background, String moderation,
                                                    String quality, String model, String format, GenerationContext context) {
        String apiKey = ApiBases.imageKey();
        if (apiKey.isBlank()) return CompletableFuture.failedFuture(new IllegalStateException("No image API key configured"));
        // Z.ai image models accept only prompt/model/size; extra OpenAI gpt-image parameters are dropped.
        Request body = ApiBases.imageZai()
                ? new Request(prompt, model, 1, size, null, null, null, null)
                : new Request(prompt, model, 1, size, background, moderation, quality, format);
        String json  = gson.toJson(body);

        HttpRequest req = GenerationContext.request(ApiBases.imagesUri(),context)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(600))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenCompose(resp -> {
                    if (resp.statusCode() != 200) {
                        return CompletableFuture.failedFuture(new RuntimeException("Image API HTTP " + resp.statusCode()));
                    }

                    Response parsed = gson.fromJson(resp.body(), Response.class);
                    Data     d      = parsed.data.get(0);          // n == 1
                    if (d.b64_json != null && !d.b64_json.isBlank()) return CompletableFuture.completedFuture(d.b64_json);
                    return CompletableFuture.failedFuture(new RuntimeException("Image response must include b64_json"));
                });
    }

    /* ────────────────────────────── INTERNAL DTOs ─────────────────────────────── */

    private record Request(String prompt,
                           String model,
                           int n,
                           String size,
                           String background,
                           String moderation,
                           String quality,
                           String output_format) {}

    private static final class Response { List<Data> data; }
    private static final class Data     { String b64_json; }
}
