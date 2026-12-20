/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

@file:Suppress("unused")

package com.github.serivesmejia.eocvsim.util.orchestration

import kotlin.coroutines.Continuation
import kotlin.reflect.KClass

interface Orchestrable {
    fun wire(orchestrator: Orchestrator)
}

class PhaseDependencies {
    private val _initDependencies = mutableListOf<Orchestrator.Dependency>()
    private val _runDependencies = mutableListOf<Orchestrator.Dependency>()
    private val _destroyDependencies = mutableListOf<Orchestrator.Dependency>()

    val initDependencies: List<Orchestrator.Dependency> get() = _initDependencies
    val runDependencies: List<Orchestrator.Dependency> get() = _runDependencies
    val destroyDependencies: List<Orchestrator.Dependency> get() = _destroyDependencies

    /**
     * @param phase if empty, will bind to all phases
     */
    fun <T : Orchestrable> dependency(target: KClass<T>, vararg phase: Orchestrator.Phase): KClass<T> {
        if (phase.isEmpty()) {
            initDependency(target)
            runDependency(target)
            destroyDependency(target)
        } else {
            for (p in phase) {
                when (p) {
                    Orchestrator.Phase.INIT -> initDependency(target)
                    Orchestrator.Phase.RUN -> runDependency(target)
                    Orchestrator.Phase.DESTROY -> destroyDependency(target)
                }
            }
        }

        return target
    }

    fun <T : Orchestrable> dependency(target: T, vararg phase: Orchestrator.Phase): T {
        if (phase.isEmpty()) {
            initDependency(target)
            runDependency(target)
            destroyDependency(target)
        } else {
            for (p in phase) {
                when (p) {
                    Orchestrator.Phase.INIT -> initDependency(target)
                    Orchestrator.Phase.RUN -> runDependency(target)
                    Orchestrator.Phase.DESTROY -> destroyDependency(target)
                }
            }
        }

        return target
    }

    inline fun <reified T : Orchestrable> dependency(target: Lazy<T>, vararg phase: Orchestrator.Phase): Lazy<T> {
        dependency(T::class, *phase)
        return target
    }

    // -- INIT DEPENDENCY SUGAR --

    fun <T : Orchestrable> initDependency(target: KClass<T>): KClass<T> {
        _initDependencies.add(Orchestrator.Dependency.Class(target))
        return target
    }

    fun <T : Orchestrable> initDependency(target: T): T {
        _initDependencies.add(Orchestrator.Dependency.Instance(target))
        return target
    }

    inline fun <reified T : Orchestrable> initDependency(target: Lazy<T>): Lazy<T> {
        initDependency(T::class)
        return target
    }

    // -- RUN DEPENDENCY SUGAR --

    fun <T : Orchestrable> runDependency(target: KClass<T>): KClass<T> {
        _runDependencies.add(Orchestrator.Dependency.Class(target))
        return target
    }

    fun <T : Orchestrable> runDependency(target: T): T {
        _runDependencies.add(Orchestrator.Dependency.Instance(target))
        return target
    }

    inline fun <reified T : Orchestrable> runDependency(target: Lazy<T>): Lazy<T> {
        runDependency(T::class)
        return target
    }

    // -- DESTROY DEPENDENCY SUGAR --

    fun <T : Orchestrable> destroyDependency(target: KClass<T>): KClass<T> {
        _destroyDependencies.add(Orchestrator.Dependency.Class(target))
        return target
    }

    fun <T : Orchestrable> destroyDependency(target: T): T {
        _destroyDependencies.add(Orchestrator.Dependency.Instance(target))
        return target
    }

    inline fun <reified T : Orchestrable> destroyDependency(target: Lazy<T>): Lazy<T> {
        destroyDependency(T::class)
        return target
    }
}

interface OrchestrableSubsystem : Orchestrable {
    val phaseDependencies: PhaseDependencies

    suspend fun init()
    suspend fun run()
    suspend fun destroy()

    override fun wire(orchestrator: Orchestrator) {
        orchestrator.register(this) {
            phase(Orchestrator.Phase.INIT) {
                target { init() }
                dependsOn(*phaseDependencies.initDependencies.toTypedArray())
            }

            phase(Orchestrator.Phase.RUN) {
                target { run() }
                dependsOn(*phaseDependencies.runDependencies.toTypedArray())
            }

            phase(Orchestrator.Phase.DESTROY) {
                target { destroy() }
                dependsOn(*phaseDependencies.destroyDependencies.toTypedArray())
            }
        }
    }
}

/**
 * Dependency helper extensions for any [OrchestrableSubsystem].
 */

/**
 * @param phase if empty, will bind to all phases
 */
fun <T : Orchestrable> OrchestrableSubsystem.dependency(target: KClass<T>, vararg phase: Orchestrator.Phase): KClass<T> {
    phaseDependencies.dependency(target, *phase)
    return target
}

fun <T : Orchestrable> OrchestrableSubsystem.dependency(target: T, vararg phase: Orchestrator.Phase): T {
    phaseDependencies.dependency(target, *phase)
    return target
}

inline fun <reified T : Orchestrable> OrchestrableSubsystem.dependency(target: Lazy<T>, vararg phase: Orchestrator.Phase): Lazy<T> {
    phaseDependencies.dependency(T::class, *phase)
    return target
}

inline fun <reified T : Orchestrable> OrchestrableSubsystem.dependency(vararg phase: Orchestrator.Phase) {
    phaseDependencies.dependency(T::class, *phase)
}

// -- INIT DEPENDENCY SUGAR --

fun <T : Orchestrable> OrchestrableSubsystem.initDependency(target: KClass<T>): KClass<T> = phaseDependencies.initDependency(target)

fun <T : Orchestrable> OrchestrableSubsystem.initDependency(target: T): T = phaseDependencies.initDependency(target)

inline fun <reified T : Orchestrable> OrchestrableSubsystem.initDependency(target: Lazy<T>): Lazy<T> {
    phaseDependencies.initDependency(T::class)
    return target
}

inline fun <reified T : Orchestrable> OrchestrableSubsystem.initDependency() {
    phaseDependencies.initDependency(T::class)
}

// -- RUN DEPENDENCY SUGAR --

fun <T : Orchestrable> OrchestrableSubsystem.runDependency(target: KClass<T>): KClass<T> = phaseDependencies.runDependency(target)

fun <T : Orchestrable> OrchestrableSubsystem.runDependency(target: T): T = phaseDependencies.runDependency(target)

inline fun <reified T : Orchestrable> OrchestrableSubsystem.runDependency(target: Lazy<T>): Lazy<T> {
    phaseDependencies.runDependency(T::class)
    return target
}

inline fun <reified T : Orchestrable> OrchestrableSubsystem.runDependency() {
    phaseDependencies.runDependency(T::class)
}

// -- DESTROY DEPENDENCY SUGAR --

fun <T : Orchestrable> OrchestrableSubsystem.destroyDependency(target: KClass<T>): KClass<T> = phaseDependencies.destroyDependency(target)

fun <T : Orchestrable> OrchestrableSubsystem.destroyDependency(target: T): T = phaseDependencies.destroyDependency(target)

inline fun <reified T : Orchestrable> OrchestrableSubsystem.destroyDependency(target: Lazy<T>): Lazy<T> {
    phaseDependencies.destroyDependency(T::class)
    return target
}

inline fun <reified T : Orchestrable> OrchestrableSubsystem.destroyDependency() {
    phaseDependencies.destroyDependency(T::class)
}

abstract class OrchestrableSubsystemBase : OrchestrableSubsystem {
    final override val phaseDependencies: PhaseDependencies = PhaseDependencies()

    open override suspend fun init() {}
    open override suspend fun run() {}
    open override suspend fun destroy() {}

    private fun isPhaseOverridden(methodName: String): Boolean {
        return try {
            val method = this::class.java.getMethod(methodName, Continuation::class.java)
            method.declaringClass != OrchestrableSubsystemBase::class.java
        } catch (_: NoSuchMethodException) {
            true
        }
    }

    override fun wire(orchestrator: Orchestrator) {
        val hasInit = isPhaseOverridden("init")
        val hasRun = isPhaseOverridden("run")
        val hasDestroy = isPhaseOverridden("destroy")

        if (!hasInit && !hasRun && !hasDestroy) {
            return
        }

        orchestrator.register(this) {
            if (hasInit) {
                phase(Orchestrator.Phase.INIT) {
                    target { init() }
                    dependsOn(*phaseDependencies.initDependencies.toTypedArray())
                }
            }

            if (hasRun) {
                phase(Orchestrator.Phase.RUN) {
                    target { run() }
                    dependsOn(*phaseDependencies.runDependencies.toTypedArray())
                }
            }

            if (hasDestroy) {
                phase(Orchestrator.Phase.DESTROY) {
                    target { destroy() }
                    dependsOn(*phaseDependencies.destroyDependencies.toTypedArray())
                }
            }
        }
    }
}
