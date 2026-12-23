package com.watermelon0117.aicraft.client.renderer;

import com.mojang.blaze3d.platform.NativeImage;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** The client thread owns both maps. Workers only decode bytes into unregistered CPU images. */
final class IconDecodeQueue {
    private static final int WINDOW = 12;
    private static final int UPLOADS_PER_FRAME = 8;
    private static final long FRAME_NANOS = 1_500_000;
    private static final ThreadPoolExecutor DECODERS = new ThreadPoolExecutor(
            2, 2, 15, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WINDOW),
            Thread.ofPlatform().daemon().name("aicraft-icons-", 1).factory());
    static { DECODERS.allowCoreThreadTimeOut(true); }

    private final LinkedHashMap<String, byte[]> pending = new LinkedHashMap<>();
    private final LinkedHashMap<String, CompletableFuture<NativeImage>> decoding = new LinkedHashMap<>();

    boolean isEmpty() {
        return pending.isEmpty() && decoding.isEmpty();
    }

    void submit(String id, byte[] png) {
        var old = decoding.remove(id);
        if (old != null) discard(old);
        pending.put(id, png);
    }

    void prioritize(String id) {
        var bytes = pending.get(id);
        if (bytes != null) pending.putFirst(id, bytes);
        var active = decoding.get(id);
        if (active != null) decoding.putFirst(id, active);
    }

    private static void discard(CompletableFuture<NativeImage> job) {
        // Cancellation alone would lose the result of a running native allocation.
        job.thenAccept(image -> { if (image != null) image.close(); });
    }

    void clear() {
        pending.clear();
        decoding.values().forEach(IconDecodeQueue::discard);
        decoding.clear();
    }

    void start() {
        // A previous connection may still have work in the bounded executor.
        while (!pending.isEmpty() && decoding.size() < WINDOW && DECODERS.getQueue().remainingCapacity() > 0) {
            var entry = pending.pollFirstEntry();
            String id = entry.getKey();
            byte[] png = entry.getValue();
            decoding.put(id, CompletableFuture.supplyAsync(() -> decode(png, !id.endsWith("__surfaces")), DECODERS));
        }
    }

    /** Called only before rendering. The receiver takes ownership of each returned NativeImage. */
    void drain(BiConsumer<String, NativeImage> install) {
        long start = System.nanoTime();
        int count = 0;
        var items = decoding.entrySet().iterator();
        while (items.hasNext() && count < UPLOADS_PER_FRAME && System.nanoTime() - start < FRAME_NANOS) {
            var item = items.next();
            var job = item.getValue();
            if (!job.isDone()) continue;
            items.remove();
            if (job.isCompletedExceptionally()) continue;
            NativeImage image = job.getNow(null);
            if (image != null) {
                install.accept(item.getKey(), image);
                count++;
            }
        }
        start();
    }

    private static NativeImage decode(byte[] png, boolean flip) {
        // Read dimensions before allocating pixels. Large atlases are rectangular and not flipped.
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 1024 || height > 1024) return null;
                return pixels(reader.read(0), flip);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException invalid) {
            return null; // Keep the last working sprite, or the renderer's fallback.
        }
    }

    private static NativeImage pixels(BufferedImage source, boolean flip) {
        int width = source.getWidth(), height = source.getHeight();
        var pixels = new NativeImage(width, height, false);
        try {
            for (int y = 0; y < height; y++) {
                int row = flip ? height - 1 - y : y;
                for (int x = 0; x < width; x++) {
                    int argb = source.getRGB(x, y);
                    int abgr = (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
                    pixels.setPixelRGBA(x, row, abgr);
                }
            }
            return pixels;
        } catch (RuntimeException | Error failure) {
            pixels.close();
            throw failure;
        }
    }
}
