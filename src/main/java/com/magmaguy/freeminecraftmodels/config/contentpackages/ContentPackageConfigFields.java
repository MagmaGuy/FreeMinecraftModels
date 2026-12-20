package com.magmaguy.freeminecraftmodels.config.contentpackages;

import com.magmaguy.magmacore.config.CustomConfigFields;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

public class ContentPackageConfigFields extends CustomConfigFields {
    @Getter
    private int version = 0;
    @Getter
    private boolean workbench;
    @Getter
    private String name;
    @Getter
    private List<String> description;
    @Getter
    private String downloadLink;
    @Getter
    private String folderName;
    @Getter
    @Setter
    private String nightbreakSlug;
    @Getter
    @Setter
    private List<String> contentFilePrefixes;
    @Getter
    @Setter
    private List<String> scriptFilePrefixes;
    // Set by a premade that is not released yet; never read from or written to its file, so the release that drops
    // the mark frees the package on every server.
    @Getter
    @Setter
    private boolean comingSoon = false;
    // A renamed premade lists the name and the description it shipped under before. A file that still holds either
    // is an unedited default and takes the new text when it loads; text a server edited stays.
    @Setter
    private String formerName;
    @Setter
    private List<String> formerDescription;

    public ContentPackageConfigFields(String filename,
                                      boolean isEnabled,
                                      String name,
                                      List<String> description,
                                      String downloadLink,
                                      String folderName) {
        super(filename, isEnabled);
        this.name = name;
        this.description = description;
        this.downloadLink = downloadLink;
        this.folderName = folderName;
        this.contentFilePrefixes = List.of();
        this.scriptFilePrefixes = List.of();
    }

    public ContentPackageConfigFields(String filename, boolean isEnabled) {
        super(filename, isEnabled);
    }

    @Override
    public void processConfigFields() {
        this.isEnabled = processBoolean("isEnabled", isEnabled, true, true);
        this.workbench = fileConfiguration.getBoolean("workbench", false);
        String currentName = name;
        List<String> currentDescription = description;
        this.name = processString("name", name, null, true);
        this.description = processStringList("description", description, null, true);
        if (formerName != null && formerName.equals(name)) {
            this.name = currentName;
            getWritableFileConfiguration().set("name", currentName);
        }
        if (formerDescription != null && formerDescription.equals(description)) {
            this.description = currentDescription;
            getWritableFileConfiguration().set("description", currentDescription);
        }
        this.downloadLink = processString("downloadLink", downloadLink, downloadLink, false);
        this.version = processInt("version", version, 0, true);
        this.folderName = processString("folderName", folderName, null, true);
        this.nightbreakSlug = processString("nightbreakSlug", nightbreakSlug, null, false);
        this.contentFilePrefixes = processStringList("contentFilePrefixes", contentFilePrefixes, List.of(folderName), false);
        this.scriptFilePrefixes = processStringList("scriptFilePrefixes", scriptFilePrefixes, List.of(folderName), false);
    }
}
