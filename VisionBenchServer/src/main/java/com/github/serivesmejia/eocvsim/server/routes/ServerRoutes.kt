/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import io.javalin.Javalin

interface ServerRoutes {
    fun register(javalin: Javalin)
}
