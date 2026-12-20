/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.eocvSimEngineModule
import com.github.serivesmejia.eocvsim.eocvSimHeadlessModule
import com.github.serivesmejia.eocvsim.util.orchestration.Orchestrable
import com.github.serivesmejia.eocvsim.util.orchestration.Orchestrator
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.runDependency
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

class OrchestrationTest : StringSpec({

    "OrchestrableSubsystemBase only registers overridden phases" {
        val log = mutableListOf<String>()

        val initOnly = object : OrchestrableSubsystemBase() {
            override suspend fun init() {
                log += "init"
            }
        }

        val runOnly = object : OrchestrableSubsystemBase() {
            override suspend fun run() {
                log += "run"
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val orchestrator = Orchestrator(scope = scope, tasks = listOf(initOnly, runOnly), name = "Test")

        orchestrator.orchestrate(Orchestrator.Phase.INIT)
        orchestrator.orchestrate(Orchestrator.Phase.RUN)
        orchestrator.orchestrate(Orchestrator.Phase.DESTROY)

        log.shouldContainExactly("init", "run")
    }

    "Headless Koin module graph resolves EOCVSim, shared CoroutineScope, and valid Orchestrator phases" {
        val koinApp = startKoin {
            modules(
                eocvSimEngineModule,
                eocvSimHeadlessModule,
                module {
                    single { EOCVSim.Parameters() }
                }
            )
        }

        try {
            val koin = koinApp.koin
            val sim = koin.get<EOCVSim>()
            val sharedScope = koin.get<CoroutineScope>()
            val orchestrator = koin.get<Orchestrator>()
            val tasks = koin.getAll<Orchestrable>()

            (sim.scope === sharedScope) shouldBe true
            tasks.any { it is ConfigManager } shouldBe true
            orchestrator.tasks.size shouldBe tasks.size

            // Verify wiring all engine tasks into an Orchestrator succeeds without duplicate or invalid registrations
            val verifyOrch = Orchestrator(scope = sharedScope, tasks = tasks, name = "Verify")
            tasks.forEach { it.wire(verifyOrch) }
        } finally {
            stopKoin()
        }
    }

    "Orchestrator executes waves in dependency order for INIT and RUN" {
        val log = mutableListOf<String>()

        class FirstTask : OrchestrableSubsystemBase() {
            override suspend fun init() { log += "init-1" }
            override suspend fun run() { log += "run-1" }
        }

        class SecondTask(first: FirstTask) : OrchestrableSubsystemBase() {
            init {
                initDependency(first)
                runDependency(first)
            }
            override suspend fun init() { log += "init-2" }
            override suspend fun run() { log += "run-2" }
        }

        val first = FirstTask()
        val second = SecondTask(first)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val orchestrator = Orchestrator(scope = scope, tasks = listOf(second, first), name = "OrderTest")

        orchestrator.orchestrate(Orchestrator.Phase.INIT)
        orchestrator.orchestrate(Orchestrator.Phase.RUN)

        log.shouldContainExactly("init-1", "init-2", "run-1", "run-2")
    }

    "Orchestrator detects circular dependencies" {
        lateinit var a: OrchestrableSubsystemBase
        lateinit var b: OrchestrableSubsystemBase

        a = object : OrchestrableSubsystemBase() {
            override suspend fun init() {}
        }
        b = object : OrchestrableSubsystemBase() {
            init { initDependency(a) }
            override suspend fun init() {}
        }
        a.phaseDependencies.initDependency(b)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val orchestrator = Orchestrator(scope = scope, tasks = listOf(a, b), name = "CycleTest")

        val ex = shouldThrow<IllegalStateException> {
            orchestrator.orchestrate(Orchestrator.Phase.INIT)
        }
        ex.message shouldContain "Circular dependency"
    }

    "Orchestrator rejects dependency on un-overridden phase" {
        class InitOnlyTask : OrchestrableSubsystemBase() {
            override suspend fun init() {}
        }

        class RunDependentTask(dep: InitOnlyTask) : OrchestrableSubsystemBase() {
            init { runDependency(dep) }
            override suspend fun run() {}
        }

        val initOnly = InitOnlyTask()
        val runDep = RunDependentTask(initOnly)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val orchestrator = Orchestrator(scope = scope, tasks = listOf(initOnly, runDep), name = "MissingPhaseTest")

        val ex = shouldThrow<IllegalStateException> {
            orchestrator.orchestrate(Orchestrator.Phase.RUN)
        }
        ex.message shouldContain "Unresolved dependency"
    }
})
