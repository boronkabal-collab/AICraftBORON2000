package com.watermelon0117.aicraft.dynamic;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

/** Production uses a read-only approval directory. Never load a private key into the game. */
public final class ReleaseSignatures {
    private static final String PROPERTY = "aicraft.releaseKeys";
    private static final String DIRECTORY = launchDirectory();
    private static final boolean TEST_NODE = ManagementFactory.getRuntimeMXBean().getInputArguments()
            .contains("-Daicraft.test.main_server=true");
    private static final PublicKey KEY = loadKey();

    private static String launchDirectory() {
        // Prefer the original -D argument even if a mod changed or cleared the property.
        String path = System.getProperty(PROPERTY);
        String flag = "-D" + PROPERTY;
        for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (arg.equals(flag)) path = "";
            else if (arg.startsWith(flag + "=")) path = arg.substring(flag.length() + 1);
        }
        return path;
    }

    static boolean required() {
        return DIRECTORY != null || !TEST_NODE;
    }

    public static boolean available() { return KEY != null; }
    public static boolean configured() { return DIRECTORY != null; }

    private static byte[] read(String file, int maximum) throws IOException {
        Path root = Path.of(DIRECTORY);
        Path path = root.resolve(file);
        if (!root.isAbsolute() || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing approval file");
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(maximum + 1);
            if (data.length > maximum) throw new IOException("Oversized approval file");
            return data;
        }
    }

    private static PublicKey loadKey() {
        if (!required() || DIRECTORY == null) return null;
        try {
            byte[] der = read("public.der", 1024);
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
            if (Arrays.equals(der, key.getEncoded())) return key;
        } catch (IOException | GeneralSecurityException | RuntimeException invalidKey) {
            // A configured but unusable trust root must never enable unsigned loading.
        }
        System.err.println("AICRAFT_RELEASE_KEY_INVALID public.der missing or invalid; all dynamic loads blocked");
        return null;
    }

    private static String field(JsonObject manifest, String name) {
        var element = manifest.get(name);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new SecurityException("Invalid signed release field " + name);
        String value = element.getAsString();
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf(0) >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new SecurityException("Invalid signed release field " + name);
        return value;
    }

    public static void verify(JsonObject manifest) {
        if (!required()) {
            if (!manifest.has("test_player_uuid") || !manifest.has("test_run_id"))
                throw new SecurityException("Test nodes only accept fixture manifests");
            return;
        }
        if (manifest.has("test_player_uuid")) throw new SecurityException("Test modules require an isolated test node");
        if (KEY == null) throw new SecurityException("Release approval key public.der missing or invalid");
        String digest = field(manifest, "sha256");
        if (!digest.matches("[0-9a-f]{64}")) throw new SecurityException("Invalid signed SHA-256");
        String client = manifest.has("client_entry_class") && !manifest.get("client_entry_class").isJsonNull()
                ? field(manifest, "client_entry_class") : "";
        String message = "AICRAFT-RELEASE-V1\n" + digest + "\n" + field(manifest, "target_key")
                + "\n" + field(manifest, "entry_class") + "\n" + client + "\n";
        try {
            byte[] signature = read(digest + ".sig", 64);
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(KEY);
            verifier.update(message.getBytes(StandardCharsets.UTF_8));
            if (signature.length == 64 && verifier.verify(signature)) return;
        } catch (IOException | GeneralSecurityException invalidSignature) {
            throw new SecurityException("Release signature missing or invalid for " + digest, invalidSignature);
        }
        throw new SecurityException("Release signature invalid for " + digest);
    }
}
