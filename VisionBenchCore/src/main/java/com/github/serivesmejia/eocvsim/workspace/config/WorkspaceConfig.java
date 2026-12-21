/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace.config;

import org.deltacv.eocvsim.plugin.api.PluginWorkspaceConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/**
 * A class that holds the configuration of a workspace.
 * This class is used to serialize and deserialize the workspace configuration.
 * The workspace configuration is stored in a file called "eocvsim_workspace.json" in the workspace directory.
 * The workspace configuration is used to store the paths of the sources and resources directories, the excluded paths and file extensions, and the EOCV-Sim version.
 */
public class WorkspaceConfig {

    public int schemaVersion = 2;
    public boolean javaCompilationEnabled = true;

    public String sourcesPath = ".";
    public String resourcesPath = ".";
    public ArrayList<String> excludedPaths = new ArrayList<>();
    public ArrayList<String> excludedFileExtensions = new ArrayList<>();

    public LinkedHashMap<String, PluginWorkspaceConfig> plugins = new LinkedHashMap<>();

    public String eocvSimVersion = "";

}
