/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui

import com.github.serivesmejia.eocvsim.util.ports.SuperAccessInteractivePrompter
import org.deltacv.eocvsim.gui.dialog.SuperAccessRequest
import javax.swing.SwingUtilities

class SwingSuperAccessPrompter : SuperAccessInteractivePrompter {
    override fun prompt(pluginName: String, warningHtml: String, untrusted: Boolean, callback: (Boolean) -> Unit) {
        SwingUtilities.invokeLater {
            SuperAccessRequest(pluginName, warningHtml, untrusted, callback)
        }
    }
}
