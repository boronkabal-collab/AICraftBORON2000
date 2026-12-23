package com.watermelon0117.aicraft.gpt.opanai;

import com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs;
import java.net.URI;

/** Bind each server-only key to its configured endpoint at startup. */
public final class ApiBases {
    private ApiBases() {}

    private static final String DEFAULT = "https://api.openai.com/v1";
    private static String textBase = DEFAULT, imageBase = DEFAULT;
    private static String textKey = "", imageKey = "";

    private static String normalize(String base) {
        String value = base == null || base.isBlank() ? DEFAULT : base.strip().replaceAll("/+$", "");
        URI uri = URI.create(value);
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost());
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !("https".equalsIgnoreCase(uri.getScheme())
                || loopback && "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid API base. Use HTTPS or loopback HTTP");
        }
        return value;
    }

    private static String fileKey(String path) {
        try {
            String key = java.nio.file.Files.readString(java.nio.file.Path.of(path)).strip();
            if (key.isEmpty() || key.codePoints().anyMatch(c -> c < 33 || c > 126))
                throw new IllegalStateException("Invalid API key file");
            return key;
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot read configured API key file");
        }
    }

    public static boolean configure() {
        String text = normalize(AICraftingTableCommonConfigs.OPENAI_API_BASE.get());
        String image = normalize(AICraftingTableCommonConfigs.OPENAI_IMAGE_API_BASE.get());
        String file = AICraftingTableCommonConfigs.OPENAI_KEY_FILE.get();
        String imageFile = AICraftingTableCommonConfigs.OPENAI_IMAGE_KEY_FILE.get();
        String key = !file.isBlank() ? fileKey(file)
                : DEFAULT.equals(text) ? System.getenv().getOrDefault("OPENAI_API_KEY", "").strip() : "";
        String icon = !imageFile.isBlank() ? fileKey(imageFile) : text.equals(image) ? key : "";
        textBase = text;
        imageBase = image;
        textKey = key;
        imageKey = icon;
        return !key.isBlank();
    }

    static String textKey() { return textKey; }
    static String imageKey() { return imageKey; }
    public static boolean zai() { return "api.z.ai".equalsIgnoreCase(URI.create(textBase).getHost()); }
    public static boolean imageZai() { return "api.z.ai".equalsIgnoreCase(URI.create(imageBase).getHost()); }

    public static URI chatUri() { return URI.create(textBase + "/chat/completions"); }
    public static URI responsesUri() { return URI.create(textBase + "/responses"); }
    public static URI imagesUri() { return URI.create(imageBase + "/images/generations"); }
}
