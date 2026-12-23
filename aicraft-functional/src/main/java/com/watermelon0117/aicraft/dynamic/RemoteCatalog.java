package com.watermelon0117.aicraft.dynamic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.watermelon0117.aicraft.network.DynamicWirePacket;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** One server-wide disk reader. No game objects are accessed on the worker. */
final class RemoteCatalog implements AutoCloseable {
    static final int LIMIT = 512, CHUNK = 18000;
    static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ID = Pattern.compile("[0-9a-f]{24}");
    private static final int MAX_JAR = 4 << 20, MAX_RESIDENT = 16 << 20;
    private final Path root;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "AICraft catalog");
        t.setDaemon(true);
        return t;
    });

    record Entry(String id, String target, String sha, int size, boolean test,
                 JsonObject manifest, String requester, DynamicWirePacket packet) {
        boolean approved() { return DynamicModules.approvedForClient(manifest, test); }
    }

    // The catalog retains only immutable metadata. Even slow connections cannot
    // pin old JARs or entire queues of encoded frames after a version change.
    private record Stamp(Object key, FileTime modified, long size) {}
    private record Indexed(Stamp manifest, Stamp request, Stamp jar, Entry entry) {}
    private final Map<Path, Indexed> index = new HashMap<>(); // worker only
    private final LinkedHashMap<String, Artifact> resident = new LinkedHashMap<>(32, .75f, true);
    private final Set<String> fetching = new HashSet<>();
    private int residentBytes;

    RemoteCatalog(Path root) { this.root = root; }

    private static Stamp stamp(Path path, int limit) throws IOException {
        var a = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile() || a.size() < 1 || a.size() > limit) throw new IOException("Invalid catalog file");
        return new Stamp(a.fileKey(), a.lastModifiedTime(), a.size());
    }

    private static byte[] read(Path path, Stamp file) throws IOException {
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes((int)file.size + 1);
            if (data.length != file.size || !file.equals(stamp(path, data.length)))
                throw new IOException("Catalog file changed during read");
            return data;
        }
    }

    private static JsonObject json(Path path, Stamp file) throws IOException {
        return JsonParser.parseString(new String(read(path, file), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private Entry inspect(Path path, boolean test) throws Exception {
        Stamp meta = stamp(path, 262144);
        Indexed prior = index.get(path);
        boolean same = prior != null && meta.equals(prior.manifest);
        if (same && prior.entry == null) return null;
        JsonObject m = same ? prior.entry.manifest : json(path, meta);
        if (!m.has("client_entry_class") || (m.has("disabled") && m.get("disabled").getAsBoolean())) {
            index.put(path, new Indexed(meta, null, null, null));
            return null;
        }
        String id = m.get("module_id").getAsString(), sha = m.get("sha256").getAsString();
        if (!ID.matcher(id).matches() || !SHA.matcher(sha).matches()) return null;
        Path jar = root.resolve("cache").resolve(sha + ".jar");
        Stamp file = stamp(jar, MAX_JAR);
        String request = m.has("request_id") ? m.get("request_id").getAsString() : "";
        Path req = ID.matcher(request).matches() ? root.resolve("requests").resolve(request + ".json") : null;
        Stamp reqMeta = null;
        if (req != null) {
            try { reqMeta = stamp(req, 262144); } catch (IOException ignored) {}
        }
        if (same && file.equals(prior.jar) && Objects.equals(reqMeta, prior.request)) return prior.entry;
        if (!same || !file.equals(prior.jar)) verify(jar, file, sha);
        JsonObject wire = m.deepCopy();
        if (reqMeta != null) {
            try { wire.addProperty("requester_uuid", json(req, reqMeta).get("requester_uuid").getAsString()); }
            catch (Exception ignored) {}
        }
        JsonObject one = new JsonObject();
        one.add("module", wire);
        Entry entry = new Entry(id, m.get("target_key").getAsString(), sha, (int)file.size, test, m,
                wire.has("requester_uuid") ? wire.get("requester_uuid").getAsString() : null,
                new DynamicWirePacket("catalog_entry", one.toString()));
        index.put(path, new Indexed(meta, reqMeta, file, entry));
        return entry;
    }

    CompletableFuture<List<Entry>> scan(boolean includeTests) {
        return CompletableFuture.supplyAsync(() -> {
            var result = new ArrayList<Entry>();
            var paths = new HashSet<Path>();
            for (String folder : includeTests ? List.of("active", "test-active") : List.of("active")) {
                Path dir = root.resolve(folder);
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) continue;
                try (var stream = Files.list(dir)) {
                    for (Path path : stream.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                        paths.add(path);
                        try {
                            Entry entry = inspect(path, folder.equals("test-active"));
                            if (entry != null) result.add(entry);
                        } catch (Exception e) {
                            index.remove(path);
                            System.err.println("AICRAFT_REMOTE_REJECTED " + path.getFileName() + " " + e.getMessage());
                        }
                    }
                } catch (IOException e) { throw new CompletionException(e); }
            }
            index.keySet().retainAll(paths);
            return List.copyOf(result);
        }, worker);
    }

    private void verify(Path jar, Stamp stamp, String sha) throws Exception {
        byte[] bytes = read(jar, stamp);
        if (!DynamicModules.hash(bytes).equals(sha)) throw new IOException("Cached module SHA256 mismatch");
        synchronized (resident) {
            if (resident.containsKey(sha)) return;
            while (residentBytes + bytes.length > MAX_RESIDENT)
                residentBytes -= resident.pollFirstEntry().getValue().bytes.length;
            resident.put(sha, new Artifact(bytes));
            residentBytes += bytes.length;
        }
    }

    private static final class Artifact {
        final byte[] bytes;
        final DynamicWirePacket[] packets;
        Artifact(byte[] bytes) {
            this.bytes = bytes;
            packets = new DynamicWirePacket[(bytes.length + CHUNK - 1) / CHUNK];
        }
        DynamicWirePacket chunk(String sha, int offset) {
            int i = offset / CHUNK;
            if (packets[i] == null) {
                byte[] slice = Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + CHUNK));
                String body = "{\"sha256\":\"" + sha + "\",\"offset\":" + offset + ",\"total\":" + bytes.length
                        + ",\"bytes\":\"" + Base64.getEncoder().encodeToString(slice) + "\"}";
                packets[i] = new DynamicWirePacket("chunk", body);
            }
            return packets[i];
        }
    }

    // Called on the server thread. A cache miss waits asynchronously for a
    // fresh hash check. Multiple readers of the same artifact share the work.
    DynamicWirePacket chunk(Entry entry, int offset) {
        Artifact artifact;
        synchronized (resident) {
            artifact = resident.get(entry.sha);
            if (artifact == null && fetching.add(entry.sha)) {
                worker.execute(() -> {
                    Path path = root.resolve("cache").resolve(entry.sha + ".jar");
                    try { verify(path, stamp(path, MAX_JAR), entry.sha); }
                    catch (Exception e) { System.err.println("AICRAFT_REMOTE_CACHE " + entry.sha + " " + e.getMessage()); }
                    finally { synchronized (resident) { fetching.remove(entry.sha); } }
                });
            }
        }
        return artifact == null ? null : artifact.chunk(entry.sha, offset);
    }

    void receipt(UUID player, String id, String body) {
        worker.execute(() -> {
            Path folder = root.resolve("client-responses").resolve(player.toString());
            try {
                Files.createDirectories(folder);
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid receipt directory");
                Path temp = folder.resolve(id + ".tmp");
                Files.writeString(temp, body, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                Files.move(temp, folder.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) { System.err.println("AICRAFT_REMOTE_RECEIPT " + e.getMessage()); }
        });
    }

    @Override public void close() { worker.shutdown(); }
}
