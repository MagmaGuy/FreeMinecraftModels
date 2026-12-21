package com.magmaguy.freeminecraftmodels.menus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdminContentMenuTest {
    @Test void groupsNestedModelsWithoutUsingOutsideDirectoryNames(@TempDir Path root) {
        var models = root.resolve("models");
        assertEquals("Basic Furniture", AdminContentMenu.folderName(
                models.resolve("Basic Furniture/Bedroom").toFile(), models.toFile()));
        assertEquals("", AdminContentMenu.folderName(root.resolve("bundled").toFile(), models.toFile()));
        assertEquals("", AdminContentMenu.folderName(models.resolve("../outside").toFile(), models.toFile()));
    }
}
