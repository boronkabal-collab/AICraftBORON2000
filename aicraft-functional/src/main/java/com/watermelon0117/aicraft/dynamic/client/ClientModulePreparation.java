package com.watermelon0117.aicraft.dynamic.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipInputStream;

/** File and class lookup only. No game state, module initializers or callbacks run here. */
final class ClientModulePreparation {
    private static final int JAR_LIMIT = 4 * 1024 * 1024;
    private static final int UNPACKED_LIMIT = 16 * 1024 * 1024;
    private static final ExecutorService READERS = Executors.newFixedThreadPool(2,
            Thread.ofPlatform().daemon().name("AICraft-module-read-", 1).factory());
    // Serialize receipt writes, including the case of an immediate runtime failure after load.
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("AICraft-module-write").factory());

    record Ready(URLClassLoader loader, Constructor<? extends DynamicClientMechanic> constructor,
                 long verifyNs, long prepareNs) {
        void release() {
            try { loader.close(); } catch (IOException ignored) {}
        }
    }

    /** Only a missing/corrupt cache record can benefit from another transfer. */
    static final class CacheMiss extends IOException {
        CacheMiss(IOException cause) { super("Client artifact missing or corrupt", cause); }
    }

    static CompletableFuture<Ready> prepare(Path file, String sha, String entry) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                long start = System.nanoTime();
                if (!sha.matches("[0-9a-f]{64}") || !entry.matches("aicraft[.]dynamic[.][A-Za-z_$][A-Za-z0-9_$.]*"))
                    throw new IllegalArgumentException("Invalid client manifest");
                byte[] bytes;
                try {
                    if (file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > JAR_LIMIT)
                        throw new IOException("Invalid client artifact");
                    try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                        bytes = input.readNBytes(JAR_LIMIT + 1);
                    }
                    if (bytes.length > JAR_LIMIT
                            || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(sha))
                        throw new IOException("Client artifact hash mismatch");
                } catch (IOException error) {
                    throw new CacheMiss(error);
                }
                long verified = System.nanoTime();
                var loader = new VerifiedLoader(sha, bytes);
                try {
                    var type = Class.forName(entry, false, loader);
                    if (type.getClassLoader() != loader)
                        throw new IllegalArgumentException("Invalid client class owner");
                    var constructor = type.asSubclass(DynamicClientMechanic.class).getDeclaredConstructor();
                    return new Ready(loader, constructor, verified - start, System.nanoTime() - verified);
                } catch (Throwable error) {
                    loader.close();
                    throw error;
                }
            } catch (Exception error) {
                throw new java.util.concurrent.CompletionException(error);
            }
        }, READERS);
    }

    // Only the integrated server commits manifests on disk. A remote cache never grants authority.
    static CompletableFuture<List<JsonObject>> localCatalog(Path root) {
        return CompletableFuture.supplyAsync(() -> {
            var result = new ArrayList<JsonObject>();
            try (var files = Files.list(root.resolve("active"))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                    if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 262144)
                        result.add(JsonParser.parseString(Files.readString(file)).getAsJsonObject());
                }
            } catch (IOException error) {
                throw new java.util.concurrent.CompletionException(error);
            }
            return List.copyOf(result);
        }, READERS);
    }

    static void capabilities(Path root) {
        WRITER.execute(() -> {
            try {
                Files.createDirectories(root);
                var info = new JsonObject();
                info.addProperty("local_dynamic_client_api", 1);
                info.addProperty("client_pid", ProcessHandle.current().pid());
                info.addProperty("client_interface", DynamicClientMechanic.class.getName());
                info.addProperty("ready_at", Instant.now().toString());
                Files.writeString(root.resolve("client-capabilities.json"), info.toString());
            } catch (Exception error) {
                System.err.println("AICRAFT_CLIENT_CAPABILITIES " + error.getClass().getSimpleName());
            }
        });
    }

    static void receipt(Path root, String id, String json) {
        if (!id.matches("[0-9a-f]{24}")) return;
        WRITER.execute(() -> {
            try {
                Path folder = Files.createDirectories(root.resolve("client-responses"));
                Path temp = folder.resolve(id + ".tmp");
                Files.writeString(temp, json);
                Files.move(temp, folder.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception error) {
                System.err.println("AICRAFT_CLIENT_RECEIPT " + error.getClass().getSimpleName());
            }
        });
    }

    /**
     * Pin the checked bytes. This also avoids a synchronous Windows ZIP open on first use,
     * a second lookup of a replaced file and following any JAR Class-Path. Only the entry
     * and its required supertypes are defined during preparation. Resource streams stay local.
     */
    private static final class VerifiedLoader extends URLClassLoader {
        private final String sha;
        private volatile Map<String,byte[]> entries;

        VerifiedLoader(String sha, byte[] bytes) throws IOException {
            super(new URL[0], DynamicClientMechanic.class.getClassLoader());
            this.sha = sha;
            Map<String,byte[]> contents = new HashMap<>();
            int left = UNPACKED_LIMIT, count = 0;
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var item = zip.getNextEntry(); item != null; item = zip.getNextEntry()) {
                    String name = item.getName();
                    if (++count > 1024 || name.length() > 240)
                        throw new IOException("Invalid client archive");
                    int limit = Math.min(left, JAR_LIMIT);
                    byte[] data = zip.readNBytes(limit + 1);
                    if (data.length > limit || contents.putIfAbsent(name, data) != null)
                        throw new IOException("Invalid client entry");
                    left -= data.length;
                }
            }
            entries = contents;
        }

        // Avoid probing every parent mod for private classes in this exact module. The shared
        // game and AICraft API must always retain their parent loader and type identity.
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("aicraft.dynamic.") || !entries.containsKey(name.replace('.', '/') + ".class"))
                return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                var type = findLoadedClass(name);
                if (type == null) type = findClass(name);
                if (resolve) resolveClass(type);
                return type;
            }
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] binary = entries.get(name.replace('.', '/') + ".class");
            if (binary == null || !name.startsWith("aicraft.dynamic.")) throw new ClassNotFoundException(name);
            return defineClass(name, binary, 0, binary.length);
        }

        @Override public URL findResource(String name) {
            byte[] resource = entries.get(name);
            if (resource == null) return null;
            try {
                var uri = new URI("aicraft-module", null, "/" + sha + "/" + name, null);
                return URL.of(uri, new URLStreamHandler() {
                    @Override protected URLConnection openConnection(URL url) {
                        return new URLConnection(url) {
                            @Override public void connect() { connected = true; }
                            @Override public int getContentLength() { return resource.length; }
                            @Override public InputStream getInputStream() { return new ByteArrayInputStream(resource); }
                        };
                    }
                });
            } catch (IOException | URISyntaxException error) {
                return null;
            }
        }

        @Override public Enumeration<URL> findResources(String name) {
            var found = findResource(name);
            return found == null ? Collections.emptyEnumeration() : Collections.enumeration(List.of(found));
        }

        @Override public void close() throws IOException {
            entries = Map.of();
            super.close();
        }
    }
}
