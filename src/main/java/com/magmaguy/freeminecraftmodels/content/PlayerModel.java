package com.magmaguy.freeminecraftmodels.content;

import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;
import com.magmaguy.freeminecraftmodels.config.props.PropScriptConfigFields;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.menus.ModelMenuHelper;
import com.magmaguy.freeminecraftmodels.pets.PetManager;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import com.magmaguy.magmacore.nightbreak.NightbreakFileUtils;
import com.magmaguy.magmacore.util.Logger;

import java.io.File;
import java.nio.file.Path;
import java.util.*;

/** Resolve identity and ownership once when a model generation becomes available. */
public record PlayerModel(String id, FileModelConverter model, ContentPackageConfigFields pack,
                          PropScriptConfigFields settings) {
    public static final String BENCH = "fmm_workbench";

    public static List<PlayerModel> loaded() {
        Set<String> petModels = new HashSet<>();
        var manager = PetManager.get();
        if (manager != null) for (var pet : manager.species()) {
            petModels.add(pet.model());
            petModels.add(pet.babyModel());
            for (var variant : pet.variants()) {
                petModels.add(variant.model());
                petModels.add(variant.babyModel());
            }
        }
        return candidates().stream().filter(model -> !petModels.contains(model.id())).toList();
    }

    /** Available during pack generation, before the live pet and mount registries are installed. */
    public static List<PlayerModel> candidates() {
        File root = canonical(ModelsFolder.resolveModelsFolder());
        Map<Path, ContentPackageConfigFields> owners = new HashMap<>();
        Set<Path> ambiguous = new HashSet<>();
        for (var pack : FMMPackage.getFmmPackages().values()) {
            var fields = pack.getContentPackageConfigFields();
            for (File file : NightbreakFileUtils.collectRootEntries(root, fields.getFolderName(), fields.getContentFilePrefixes())) {
                Path path = file.toPath().normalize();
                if (owners.putIfAbsent(path, fields) != null) ambiguous.add(path);
            }
        }
        List<PlayerModel> models = new ArrayList<>();
        for (var model : FileModelConverter.liveModels()) {
            if (!model.isRegisteredModel() || !ModelMenuHelper.isMenuModel(model)) continue;
            String id = ModelMenuHelper.getMenuModelId(model);
            if (id.equals(BENCH)) continue;
            File sibling = PropScriptManager.resolveSiblingYml(model);
            if (sibling == null) continue;
            var settings = ItemScriptManager.getPropDefinition(sibling);
            if (settings != null && (!settings.isEnabled() || settings.isCustomItem()
                    || settings.getUnavailableReason() != null
                    || !sameSibling(settings.getFile(), sibling))) continue;
            Path source = canonical(model.getSourceFile()).toPath();
            if (!source.startsWith(root.toPath())) continue;
            Path entry = root.toPath().resolve(root.toPath().relativize(source).getName(0));
            if (ambiguous.contains(entry)) {
                Logger.warn("More than one pack claims " + entry + ". Omitting " + id + " from player menus.");
                continue;
            }
            var owner = owners.get(entry);
            if (owner != null && !owner.isEnabled()) continue;
            models.add(new PlayerModel(id, model, owner, settings));
        }
        return List.copyOf(models);
    }

    private static File canonical(File file) {
        try { return file.getCanonicalFile(); }
        catch (java.io.IOException unavailable) { return file.getAbsoluteFile(); }
    }

    private static boolean sameSibling(File file, File sibling) {
        if (file == null) return false;
        try { return java.nio.file.Files.isSameFile(file.toPath(), sibling.toPath()); }
        catch (java.io.IOException missing) { return false; }
    }

    public String packName() {
        return pack == null || pack.getName() == null ? ""
                : com.magmaguy.magmacore.util.ChatColorConverter.convert(pack.getName());
    }
}
