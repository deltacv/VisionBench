/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.fps

import java.util.concurrent.locks.LockSupport

class FpsLimiter(var maxFPS: Double = 30.0) {

    private var nextFrameNanos = 0L

    @Throws(InterruptedException::class)
    fun sync() {
        val fps = maxFPS
        if (fps <= 0.0) {
            nextFrameNanos = System.nanoTime()
            return
        }

        val framePeriodNanos = (1_000_000_000.0 / fps).toLong()
        val now = System.nanoTime()

        if (nextFrameNanos == 0L) {
            nextFrameNanos = now + framePeriodNanos
            return
        }

        val remaining = nextFrameNanos - now
        if (remaining > 0L) {
            val sleepMs = (remaining - 1_500_000L) / 1_000_000L
            if (sleepMs > 0L) {
                Thread.sleep(sleepMs)
            }
            while (System.nanoTime() < nextFrameNanos) {
                if (Thread.interrupted()) throw InterruptedException()
                val left = nextFrameNanos - System.nanoTime()
                if (left > 100_000L) {
                    LockSupport.parkNanos(left / 2)
                } else {
                    Thread.onSpinWait()
                }
            }
        }

        val after = System.nanoTime()
        nextFrameNanos = if (after - nextFrameNanos > framePeriodNanos) {
            after + framePeriodNanos
        } else {
            nextFrameNanos + framePeriodNanos
        }
    }

}
