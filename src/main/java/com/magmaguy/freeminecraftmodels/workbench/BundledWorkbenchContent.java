package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.magmacore.config.ConfigurationEngine;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class BundledWorkbenchContent {
    private static final String MODEL = "models/fmm_default_workbench/fmm_workbench";

    private BundledWorkbenchContent() {}

    public static void install(JavaPlugin plugin) {
        // Only replace exact copies of the unmarked artwork and iron recipe from the prototype (424f4ed4).
        install(plugin, MODEL + ".bbmodel", 68_998, "d3145f9267edc22f806f003cc0c667158f1258cf13586597d0d7a30b35774b11");
        install(plugin, MODEL + ".json", 34_899, "ad6d8f292e33c3bae59da0df70bb83d4f7d5f7808d49adb27bc65acf960ddf54");
        install(plugin, MODEL + ".yml", 194, "c74d1ec54ade580506d1be018c23dbb4aee930b3de607900b8352a6d55bb13ea");
        install(plugin, "workbench.yml", 850, "3326f9d2e6003db08be5a7c024ffa9a3dd29bebaa4f94c712594d20977667ed2");
    }

    private static void install(JavaPlugin plugin, String resource, int originalSize, String originalHash) {
        var path = plugin.getDataFolder().toPath().resolve(resource);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            plugin.saveResource(resource, false);
            return;
        }
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != originalSize) return;
            byte[] content = Files.readAllBytes(path);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            if (!HexFormat.of().formatHex(digest).equals(originalHash)) return;
            try (var source = plugin.getResource(resource)) {
                if (source == null) throw new IOException("Missing bundled resource " + resource);
                ConfigurationEngine.fileSaverSerialized(new String(source.readAllBytes(), StandardCharsets.UTF_8), path.toFile());
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not update " + resource, failure);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
