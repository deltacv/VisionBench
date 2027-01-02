/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.exception.handling

import com.github.serivesmejia.eocvsim.currentMainThread
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import org.deltacv.common.util.loggerForThis
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.GraphicsEnvironment
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

object EOCVSimUncaughtExceptionHandler : Thread.UncaughtExceptionHandler, KoinComponent {

    const val MAX_UNCAUGHT_EXCEPTIONS_BEFORE_CRASH = 3

    @JvmStatic
    fun register() {
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    val logger by loggerForThis()

    private val crashReporter: CrashReporter by inject()
    private val onCrash: EventHandler by inject(named("onCrash"))

    private val uncaughtExceptionsCount = AtomicInteger(0)
    private val hasCrashed = AtomicBoolean(false)

    override fun uncaughtException(t: Thread, e: Throwable) {
        //we don't want the whole app to crash on a simple interrupted exception right?
        if (e is InterruptedException) {
            logger.warn("Uncaught InterruptedException thrown in Thread ${t.name}, it will be interrupted", e)
            t.interrupt()
            return
        }

        val count = uncaughtExceptionsCount.incrementAndGet()

        logger.error("Uncaught exception thrown in \"${t.name}\" thread", e)

        val isEdt = !GraphicsEnvironment.isHeadless() && SwingUtilities.isEventDispatchThread()

        // Exit if uncaught exception happened in the main thread
        // since we would be basically in an invalid state if that happened
        if (t == currentMainThread || isEdt || e !is Exception || count > MAX_UNCAUGHT_EXCEPTIONS_BEFORE_CRASH) {
            if (!hasCrashed.compareAndSet(false, true)) {
                return
            }
            val file = CrashReport(e).saveCrashReport()

            logger.warn("If this error persists, open an issue on EOCV-Sim's GitHub attaching the crash report file.")
            logger.warn("The application will exit now (exit code 1)")

            onCrash.run()

            crashReporter.reportCrash(file.readText())

            exitProcess(1)
        } else {
            CrashReport(e).saveCrashReport("lasterror-eocvsim")

            //if not, eocv sim might still be working (e.g a crash from a MatPoster thread)
            //so we might not need to exit in this point, but we'll need to send a warning
            //to the user
            logger.warn("If this error persists, open an issue on EOCV-Sim's GitHub.")
            logger.warn("The application might not work as expected from this point")
        }
    }

}
