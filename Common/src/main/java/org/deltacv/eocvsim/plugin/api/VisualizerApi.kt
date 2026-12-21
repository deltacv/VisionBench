/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import javax.swing.JFrame
import javax.swing.JPanel

/**
 * Main entry point for interacting with the visualizer UI.
 *
 * Provides access to the main window, UI lifecycle hooks, menus,
 * sidebar tabs, and dialog creation facilities.
 */
abstract class VisualizerApi(owner: EOCVSimPlugin) : Api(owner) {
    /**
     * The visualizer window frame.
     *
     * May be null if the visualizer has not been created yet or
     * is running in headless mode.
     */
    abstract val frame: JFrame?

    /**
     * Fired when the visualizer UI is created and ready.
     *
     * Hooks attached here are guaranteed to run after UI components
     * are initialized.
     */
    abstract val creationHook: HookApi

    /**
     * Access to the top menu bar APIs.
     */
    abstract val topMenuBarApi: VisualizerTopMenuBarApi

    /**
     * Access to the visualizer sidebar APIs.
     */
    abstract val sidebarApi: VisualizerSidebarApi

    /**
     * Access to the main OpenCV viewport API.
     */
    abstract val viewportApi: VisualizerViewportApi

    /**
     * Create some of the components used by the
     */
    abstract val visualizerComponentsFactoryApi: VisualizerComponentsFactoryApi

    /**
     * Factory for creating dialogs tied to the visualizer.
     */
    abstract val dialogFactoryApi: DialogFactoryApi
}

/**
 * API for accessing and modifying the visualizer's top menu bar.
 */
abstract class VisualizerTopMenuBarApi(owner: EOCVSimPlugin) : Api(owner) {
    /**
     * The "File" menu.
     */
    abstract val fileMenuApi: JMenuApi

    /**
     * The "Workspace" menu.
     */
    abstract val workspaceMenuApi: JMenuApi

    /**
     * Alias for [workspaceMenuApi] pointing to the unified "Project" menu.
     */
    open val projectMenuApi: JMenuApi get() = workspaceMenuApi

    /**
     * The "Help" menu.
     */
    abstract val helpMenuApi: JMenuApi
}

/**
 * API for interacting with the visualizer sidebar.
 *
 * The sidebar is composed of tabs that can be added or removed
 * dynamically by plugins.
 */
abstract class VisualizerSidebarApi(owner: EOCVSimPlugin) : Api(owner) {
    /**
     * Fired whenever the active sidebar tab changes.
     */
    abstract val tabChangeHook: HookApi

    /**
     * Adds a new tab to the sidebar.
     *
     * @param tab tab instance to add
     */
    abstract fun addTab(tab: Tab)

    /**
     * Removes an existing tab from the sidebar.
     *
     * @param tab tab instance to remove
     */
    abstract fun removeTab(tab: Tab)

    /**
     * Checks whether the given tab is currently active.
     *
     * @param tab tab to check
     * @return true if the tab is active
     */
    abstract fun isActive(tab: Tab): Boolean

    /**
     * Represents a single sidebar tab.
     *
     * Implementations are responsible for creating their UI and reacting
     * to activation state changes.
     *
     * All API members implemented by a tab subclass **must** follow the standard
     * [Api] contract: method implementations should be wrapped with [apiImpl],
     * and exposed fields should be declared using [apiField], to ensure proper
     * lifecycle tracking and automatic invalidation when the owning plugin
     * is disabled.
     */
    abstract class Tab(owner: EOCVSimPlugin) : Api(owner) {
        /**
         * Display title of the tab.
         */
        abstract val title: String

        /**
         * Called when the tab becomes active.
         */
        abstract fun onActivated()

        /**
         * Called when the tab is no longer active.
         */
        abstract fun onDeactivated()

        /**
         * Creates the UI contents of this tab.
         *
         * @param target panel into which the tab UI should be built
         */
        abstract fun create(target: JPanel)

        /**
         * Sidebar tabs do not manage external resources and
         * require no explicit cleanup by default.
         */
        override fun disableApi() {}
    }
}

/**
 * API for interacting with the visualizer's main OpenCV viewport.
 */
abstract class VisualizerViewportApi(owner: EOCVSimPlugin) : Api(owner) {
    /**
     * Activates the viewport. This does not affect the main
     * pipeline processing, it simply enables the visualization
     * of the current pipeline's output.
     */
    abstract fun activate()

    /**
     * Deactivates the viewport. This does not affect the main
     * pipeline processing, it simply disables the visualization
     * of the current pipeline's output, as it stops rendering
     * incoming frames.
     */
    abstract fun deactivate()

    abstract fun setFpsMeterEnabled(enabled: Boolean)
}
