package com.magmaguy.freeminecraftmodels.workbench;

import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.util.List;

public final class BundledWorkbenchContent {
    private BundledWorkbenchContent() {}

    public static void install(JavaPlugin plugin) {
        for (String extension : List.of(".bbmodel", ".yml", ".json")) {
            String path = "models/fmm_default_workbench/fmm_workbench" + extension;
            if (!new File(plugin.getDataFolder(), path).exists()) plugin.saveResource(path, false);
        }
    }
}
