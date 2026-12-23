package com.watermelon0117.aicraft.gpt.opanai;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.watermelon0117.aicraft.gpt.GenerationContext;

import java.util.concurrent.CompletableFuture;

public class GPTItemGenerator {
    private static final String inst = "given a minecraft item, please answer following questions:\n" +
            "visual_description(one sentence describe the finished item's appearance, matching its authoritative geometry and mechanic; for a block with a food/picture panel describe that panel's illustration, not a repeated image of the whole block)?\n" +
            "is_shapeless_crafting(true if is mixing, combine, etc)?\n" +
            "is_tool?\n" +
            "tier(equivalent in wooden, stone, iron, diamond, netherite, bedrock, golden)?\n" +
            "is_suitable_for_breaking_stone(like pickaxe)?\n" +
            "is_suitable_for_breaking_woods(like axe)?\n" +
            "is_suitable_for_breaking_dirt(like shovel)?\n" +
            "is_suitable_to_plow(like hoe)?\n" +
            "is_melee_weapon?\n" +
            "damage(low, normal, high)?\n" +
            "attack_speed(slow, normal, fast)?\n" +
            "is_edible?\n" +
            "nutrition_value(0 to 20, apple is 4 for reference)?\n" +
            "food_is_solid_or_liquid?\n";
    private final OpenAIChatClient client = new OpenAIChatClient("gpt-4.1", 1.0, 2048, "", "json_object");
    private final Gson gson = new GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();
    private final GPTImageGenerator imgClient = new GPTImageGenerator();

    private static String buildPrompt(String name, String[] in, String properties) {
        String r = String.format("Recipe:\n" +
                        "\tTop Left: %s\n" +
                        "\tTop: %s\n" +
                        "\tTop Right: %s\n" +
                        "\tLeft: %s\n" +
                        "\tCenter: %s\n" +
                        "\tRight: %s\n" +
                        "\tBottom Left: %s\n" +
                        "\tBottom: %s\n" +
                        "\tBottom Right: %s\n",
                in[0], in[1], in[2], in[3], in[4], in[5], in[6], in[7], in[8]
        );
        return inst + "\n" + com.watermelon0117.aicraft.abilities.AbilityPlanner.ITEM_IDENTITY_INSTRUCTIONS + "\nItem identity, selected concept and executable design must agree with the flags. A named standalone food must have is_edible=true, nutrition_value>0 and food_is_solid_or_liquid set. A cleaver/axe stays a tool even if its name mentions chicken. Do not invent a food interpretation from a tool display name.\nDesign useful EXECUTABLE behavior from these real ingredient properties: " + properties + "\n" + com.watermelon0117.aicraft.abilities.AbilityDesign.INSTRUCTIONS + String.format("Item: %s\n", name) + r + "\nplease answer in json format";
    }

    public CompletableFuture<GPTItemGeneratorResult> generate(String id, String[] recipe, String properties, String user) {
        String prompt = buildPrompt(id, recipe, properties);
        var schema = com.google.gson.JsonParser.parseString("{\"type\":\"object\"}").getAsJsonObject();
        return OpenAIResponsesClient.json(prompt, schema).thenCompose(response -> {
            String rawJson = response.toString();
            ItemResult json = gson.fromJson(rawJson, ItemResult.class);
            if (json.visual_description == null) json.visual_description = "";
            return imgClient.generateItem(id, json.visual_description).thenApply(textureB64 ->
                    new GPTItemGeneratorResult(rawJson, textureB64, json));
        });
    }

    public CompletableFuture<String> generateVisualOnly(String name, com.watermelon0117.aicraft.common.ItemStackArray recipe,String orientation) {
        return generateVisualOnly(name, recipe, orientation, null);
    }
    public CompletableFuture<String> generateVisualOnly(String name, com.watermelon0117.aicraft.common.ItemStackArray recipe,
                                                         String orientation, GenerationContext context) {
        // The image model receives identity and materials directly: no text concept/code request.
        String visual = "Minecraft inventory icon for " + name + ". Ingredients in the crafting grid: "
            + java.util.Arrays.toString(recipe.getDisplayNames())
            + ". Visual layout: " + orientation + ". Depict the finished object clearly in the original Minecraft pixel-art style. No text, labels, stats or description.";
        return imgClient.generateItem(name,visual,context);
    }

    public record GPTItemGeneratorResult(String rawJson, String b64Tex, ItemResult json) {
    }
}





















