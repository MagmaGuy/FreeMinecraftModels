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
import java.util.Map;

public final class BundledWorkbenchContent {
    private static final String MODEL = "models/fmm_default_workbench/fmm_workbench";

    private BundledWorkbenchContent() {}

    public static void install(JavaPlugin plugin) {
        // Upgrade only untouched development models. Match each file independently.
        install(plugin, MODEL + ".bbmodel", Map.of(
                68_998L, "d3145f9267edc22f806f003cc0c667158f1258cf13586597d0d7a30b35774b11",
                69_869L, "b914041a7b609eb40afbac45d91b889ec0ab72a36d065442b16df7219ffbbd23",
                90_993L, "e922a039176ccbb9a81c0ae9f5e711af8f0ab327a628028072444c042a9fca28"));
        install(plugin, MODEL + ".json", Map.of(
                34_899L, "ad6d8f292e33c3bae59da0df70bb83d4f7d5f7808d49adb27bc65acf960ddf54",
                35_695L, "8c6c87ce746ec8912312be9a1cb775219ffe9e053765c163d6729fd2286312c3"));
        install(plugin, MODEL + ".yml", Map.of(194L, "c74d1ec54ade580506d1be018c23dbb4aee930b3de607900b8352a6d55bb13ea"));
        install(plugin, "workbench.yml", Map.of(850L, "3326f9d2e6003db08be5a7c024ffa9a3dd29bebaa4f94c712594d20977667ed2"));
    }

    private static void install(JavaPlugin plugin, String resource, Map<Long, String> originalHashesBySize) {
        var path = plugin.getDataFolder().toPath().resolve(resource);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            plugin.saveResource(resource, false);
            return;
        }
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return;
            String originalHash = originalHashesBySize.get(Files.size(path));
            if (originalHash == null) return;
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
