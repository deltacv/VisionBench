/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.compiler

import org.eclipse.jdt.internal.compiler.tool.EclipseCompiler
import javax.tools.JavaCompiler

val compiler by lazy {
    Compiler("Eclipse", EclipseCompiler())
}

data class Compiler(val name: String, val javaCompiler: JavaCompiler)
