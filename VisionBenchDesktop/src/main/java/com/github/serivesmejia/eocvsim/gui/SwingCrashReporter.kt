/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui

import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import javax.swing.JOptionPane

class SwingCrashReporter(private val dialogFactory: DialogFactory) : CrashReporter {
    override fun reportCrash(crash: String, headerText: String?) {
        runBlocking {
            launch(Dispatchers.Swing) {
                if (headerText != null) {
                    dialogFactory.instantiateCrashReport(crash = crash, headerText = headerText)
                } else {
                    dialogFactory.instantiateCrashReport(crash = crash)
                }
            }
        }
    }

    override fun showInstanceAlreadyRunning(message: String) {
        JOptionPane.showMessageDialog(
            null,
            message,
            "Error",
            JOptionPane.ERROR_MESSAGE
        )
    }
}
