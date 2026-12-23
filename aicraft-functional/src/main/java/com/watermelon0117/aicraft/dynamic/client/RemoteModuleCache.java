package com.watermelon0117.aicraft.dynamic.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Serial I/O worker for one trusted connection. Disk contains content, never
 * permission to load it. Only a fresh server manifest makes a file eligible.
 */
final class RemoteModuleCache {
    static final int MAX_ENTRIES = 512;
    private static final int MAX_JAR = 4 * 1024 * 1024;
    private static final Pattern SHA = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern ENTRY = Pattern.compile("aicraft[.]dynamic[.][A-Za-z_$][A-Za-z0-9_$.]*");
    private static final Base64.Encoder COMPACT = Base64.getEncoder().withoutPadding();
    private final Path directory;
    private final Set<String> available = new HashSet<>();
    private final Map<String, Partial> chunks = new HashMap<>();
    private final LinkedHashMap<String, JsonObject> incoming = new LinkedHashMap<>();
    private boolean collecting, streaming, committed, modern, waitForBegin;
    private int received;
    private long started;
    private volatile List<JsonObject> visible;

    RemoteModuleCache(Path game, String server) {
        directory = game.resolve("aicraft/module-cache-v1")
                .resolve(hash(server.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
    }

    Path artifact(String sha) {
        if (!SHA.matcher(sha).matches()) throw new IllegalArgumentException("Invalid module digest");
        return directory.resolve(sha + ".jar");
    }

    List<JsonObject> catalog() { return visible; }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void ensureDirectory(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe cache directory");
    }

    // Load only the last committed per-host index. A broken or missing index
    // costs a re-download, not the ability to join. Never scan legacy sessions.
    JsonObject hello(boolean cold) throws IOException {
        ensureDirectory(directory.getParent().getParent());
        ensureDirectory(directory.getParent());
        ensureDirectory(directory);
        started = System.nanoTime();
        available.clear();
        chunks.clear();
        collecting = false;
        incoming.clear();
        received = 0;
        waitForBegin = cold && modern;
        var known = new JsonArray();
        var index = directory.resolve("index.txt");
        if (!cold && Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)) {
            try (var stream = Files.newInputStream(index, LinkOption.NOFOLLOW_LINKS)) {
                var ids = new String(stream.readNBytes(96 * MAX_ENTRIES), StandardCharsets.US_ASCII);
                for (String line : ids.split("\n")) {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    if (available.size() >= MAX_ENTRIES) break;
                    if (line.length() < 65 || line.charAt(64) != ' ') continue;
                    String id = line.substring(0, 64);
                    if (SHA.matcher(id).matches() && !available.contains(id) && line.equals(stamp(id))) {
                        available.add(id);
                        known.add(COMPACT.encodeToString(HexFormat.of().parseHex(id)));
                    }
                }
            } catch (IOException ignored) {
                // Continue with the subset already found.
            }
        }
        var hello = new JsonObject();
        hello.addProperty("cache_v", 1);
        hello.add("known", known);
        return hello;
    }

    // Only a transfer hint. ClientModulePreparation always checks the digest
    // of the exact bytes used for loading, even when size and time match.
    private String stamp(String id) {
        try {
            var attr = Files.readAttributes(artifact(id), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attr.isRegularFile() && attr.size() > 0 && attr.size() <= MAX_JAR)
                return id + " " + attr.size() + " " + attr.lastModifiedTime().toMillis();
        } catch (IOException ignored) {}
        return null;
    }

    private boolean verify(String id) {
        var path = artifact(id);
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
            long size = Files.size(path);
            if (size <= 0 || size > MAX_JAR) return false;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes((int)size + 1);
                return bytes.length == size && hash(bytes).equals(id);
            }
        } catch (IOException unavailable) { return false; }
    }

    private void save(Path path, byte[] bytes) throws IOException {
        var temp = Files.createTempFile(directory, ".partial-", ".tmp");
        try {
            Files.write(temp, bytes, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }

    private record Partial(int size, ByteArrayOutputStream data) {}

    private void chunk(JsonObject data) throws IOException {
        String id = data.get("sha256").getAsString();
        int total = data.get("total").getAsInt(), offset = data.get("offset").getAsInt();
        if (!SHA.matcher(id).matches() || total < 1 || total > MAX_JAR || offset < 0)
            throw new IOException("Invalid module chunk");
        if (offset == 0) {
            if (chunks.size() >= 4) throw new IOException("Too many partial modules");
            chunks.put(id, new Partial(total, new ByteArrayOutputStream(Math.min(total, 18000))));
        }
        var part = chunks.get(id);
        byte[] bytes = Base64.getDecoder().decode(data.get("bytes").getAsString());
        if (part == null || part.size != total || part.data.size() != offset ||
                bytes.length == 0 || bytes.length > 18000 || offset + bytes.length > total)
            throw new IOException("Out-of-order module chunk");
        part.data.writeBytes(bytes);
        if (part.data.size() < total) return;
        chunks.remove(id);
        byte[] jar = part.data.toByteArray();
        if (!hash(jar).equals(id)) throw new IOException("Module integrity check failed");
        if (!available.contains(id) || !verify(id)) save(artifact(id), jar);
        available.add(id);
        received++;
    }

    void accept(String kind, String text) throws IOException {
        if (waitForBegin && !kind.equals("catalog_begin")) return;
        var data = JsonParser.parseString(text).getAsJsonObject();
        switch (kind) {
            case "chunk" -> chunk(data); // Legacy servers send all chunks before catalog_begin.
            case "catalog_begin" -> {
                incoming.clear();
                collecting = true;
                waitForBegin = false;
                modern = data.has("cache_v") && data.get("cache_v").getAsInt() == 1;
                streaming = !committed && visible == null && modern;
            }
            case "catalog_entry" -> {
                if (!collecting || incoming.size() >= MAX_ENTRIES) throw new IOException("Unexpected catalog entry");
                var m = data.getAsJsonObject("module");
                String id = m.get("module_id").getAsString(), sha = m.get("sha256").getAsString();
                String target = m.get("target_key").getAsString();
                if (!id.matches("[0-9a-f]{24}") || target.isBlank() || !SHA.matcher(sha).matches()
                        || !ENTRY.matcher(m.get("client_entry_class").getAsString()).matches()
                        || !m.has("version") || !m.get("version").isJsonPrimitive()
                        || (m.has("disabled") && m.get("disabled").getAsBoolean())
                        || incoming.containsKey(target)) throw new IOException("Invalid catalog entry");
                if (!available.contains(sha)) {
                    if (!verify(sha)) throw new IOException("Missing verified module");
                    available.add(sha);
                }
                if (!Files.isRegularFile(artifact(sha), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Module removed");
                incoming.put(target, m);
                if (streaming) visible = List.copyOf(incoming.values());
            }
            case "catalog_end" -> {
                if (!collecting) throw new IOException("Unexpected catalog end");
                // A superseded version may be withdrawn mid-transfer. Only
                // complete artifacts with a matching catalog entry are visible.
                chunks.clear();
                collecting = false;
                committed = true;
                var wanted = new LinkedHashSet<String>();
                for (var m : incoming.values()) wanted.add(m.get("sha256").getAsString());
                available.retainAll(wanted);
                visible = List.copyOf(incoming.values());
                int reused = Math.max(0, wanted.size() - received);
                System.out.println("AICRAFT_CATALOG entries=" + visible.size() + " downloaded=" + received +
                        " reused=" + reused + " elapsed_ms=" + (System.nanoTime() - started)/1_000_000);
                received = 0;
                started = System.nanoTime();
                // Index persistence is optional. Do not retry a successful transfer on a write failure.
                try {
                    var index = new StringBuilder();
                    for (String id : wanted) {
                        String line = stamp(id);
                        if (line != null) index.append(line).append('\n');
                    }
                    save(directory.resolve("index.txt"), index.toString().getBytes(StandardCharsets.US_ASCII));
                } catch (IOException unavailable) { System.err.println("AICRAFT_CACHE_INDEX_WRITE_FAILED"); }
            }
            default -> throw new IOException("Unknown module frame");
        }
    }
}
