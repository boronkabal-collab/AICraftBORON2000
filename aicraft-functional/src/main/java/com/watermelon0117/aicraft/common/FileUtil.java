package com.watermelon0117.aicraft.common;

import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;

public class FileUtil {
    private static final Object MIGRATION_LOCK = new Object();
    private static boolean textureMigrationDone;

    public static File getTextureFolder() {
        Path world = ServerLifecycleHooks.getCurrentServer().getWorldPath(LevelResource.ROOT);
        Path folder = world.resolve("aicraft").resolve("textures");
        migrateLegacyTextureFolder(world, folder);
        return ensureExist(folder.toFile());
    }

    public static File getTempFolder(String name) {
        File folder = new File("./aicraft/process/");
        ensureExist(folder);
        return new File(folder, name);
    }

    public static File getArchiveFolder(String name) {
        File folder = new File("./aicraft/images/");
        ensureExist(folder);
        return new File(folder, name);
    }

    /**
     * Older builds concatenated "\\aicraft\\textures" onto the world path string. On Windows
     * that still resolved to world/aicraft/textures, but on Linux it created a single
     * directory literally named "<world>\aicraft\textures" beside the world, and generated
     * PNGs were written there. Move such files into the portable location once: identical
     * files are merged, conflicting files keep both copies, and a report is written.
     * The migration is idempotent: repeated runs find nothing left to move.
     */
    private static void migrateLegacyTextureFolder(Path world, Path folder) {
        synchronized (MIGRATION_LOCK) {
            if (textureMigrationDone) return;
            if (world.getParent() == null) return;
            Path legacy = world.getParent().resolve(world.getFileName().toString() + "\\aicraft\\textures").toAbsolutePath().normalize();
            Path target = folder.toAbsolutePath().normalize();
            // On Windows the concatenated path resolves to the same folder; nothing to migrate.
            if (legacy.equals(target) || legacy.startsWith(target) || target.startsWith(legacy)) return;
            if (!Files.isDirectory(legacy)) return;
            try {
                Files.createDirectories(target);
                StringBuilder report = new StringBuilder();
                int moved = 0, conflicts = 0;
                try (var files = Files.list(legacy)) {
                    for (Path source : files.filter(Files::isRegularFile).sorted().toList()) {
                        Path destination = target.resolve(source.getFileName().toString());
                        if (!Files.exists(destination)) {
                            Files.move(source, destination);
                            report.append("moved\t").append(source.getFileName()).append('\n');
                            moved++;
                        } else if (sha256(source).equals(sha256(destination))) {
                            Files.deleteIfExists(source);
                            report.append("merged-identical\t").append(source.getFileName()).append('\n');
                            moved++;
                        } else {
                            String base = source.getFileName().toString();
                            int dot = base.lastIndexOf('.');
                            String suffix = sha256(source).substring(0, 8);
                            String keptName = dot > 0 ? base.substring(0, dot) + "." + suffix + base.substring(dot) : base + "." + suffix;
                            Files.move(source, target.resolve(keptName), StandardCopyOption.REPLACE_EXISTING);
                            report.append("conflict-kept-both\t").append(source.getFileName()).append('\t').append(keptName).append('\n');
                            conflicts++;
                        }
                    }
                }
                // Remove the legacy directory only when it is empty; never destroy data.
                try (var remaining = Files.list(legacy)) {
                    if (remaining.findAny().isEmpty()) Files.deleteIfExists(legacy);
                }
                if (moved > 0 || conflicts > 0) {
                    report.insert(0, "Legacy texture folder migration from " + legacy + "\nmoved=" + moved + " conflicts=" + conflicts + "\n");
                    Files.writeString(target.resolve("texture-migration-report.txt"), report.toString());
                    System.out.println("AICRAFT_TEXTURE_MIGRATION moved=" + moved + " conflicts=" + conflicts);
                }
                textureMigrationDone = true;
            } catch (Exception error) {
                System.err.println("AICRAFT_TEXTURE_MIGRATION_FAILED " + error);
            }
        }
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    private static File ensureExist(File folder) {
        if (!folder.exists()) {
            if (!folder.mkdirs()) {
                throw new RuntimeException("Failed to create directory: " + folder);
            }
        } else if (!folder.isDirectory()) {
            throw new RuntimeException("Path exists but is not a directory: " + folder);
        }
        return folder;
    }
}
