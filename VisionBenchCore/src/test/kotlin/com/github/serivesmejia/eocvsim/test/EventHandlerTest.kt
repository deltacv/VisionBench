/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class EventHandlerTest : StringSpec({

    "EventHandler invokes persistent listeners until removed and once listeners only once" {
        val handler = EventHandler("TestEvent")
        var persistentCount = 0
        var onceCount = 0

        handler.attach {
            persistentCount++
            if (persistentCount == 2) {
                removeListener()
            }
        }
        handler.once { onceCount++ }

        handler.run()
        handler.run()
        handler.run()

        persistentCount shouldBe 2
        onceCount shouldBe 1
    }

    "EventHandler callRightAway InPlace executes newly attached listeners immediately" {
        val handler = EventHandler("RightAwayEvent", EventHandler.CallRightAway.InPlace)
        var calls = 0

        handler.attach { calls++ }
        handler.once { calls++ }

        calls shouldBe 2
    }

    "ParamEventHandler delivers payloads to persistent and once listeners" {
        val handler = ParamEventHandler<String>("PayloadEvent")
        val received = mutableListOf<String>()
        var onceValue: String? = null

        handler.attachPayload { payload -> received += payload }
        handler.oncePayload { payload -> onceValue = payload }

        handler.run("first")
        handler.run("second")

        received.shouldContainExactly("first", "second")
        onceValue shouldBe "first"
    }
})
