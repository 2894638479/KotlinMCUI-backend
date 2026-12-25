package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslPlatformMetadata
import io.github.u2894638479.kotlinmcui.backend.Environment
import net.neoforged.api.distmarker.Dist
import net.neoforged.fml.loading.FMLEnvironment
import net.neoforged.fml.loading.FMLLoader
import net.neoforged.fml.loading.FMLPaths

internal object Metadata: DslPlatformMetadata {
    override val configDir get() = FMLPaths.CONFIGDIR.get()
    override val gameDir get() = FMLPaths.GAMEDIR.get()
    override val gameVersion get() = FMLLoader.versionInfo().mcVersion
    override val gameLoader get() = "neoforge"

    /**
     * The real side, not a guess: the entry system filters its hooks by this, so a dedicated
     * server must report [Environment.SERVER] or the server-only entries never run.
     *
     * This line's FML (loader 4.0.42) exposes the side as the public static field
     * `FMLEnvironment.dist`; the `FMLEnvironment.getDist()` accessor only appears on the 26.3
     * line (loader 10.x), so the field is the one that compiles here.
     */
    override val environment get() = when (FMLEnvironment.dist) {
        Dist.CLIENT -> Environment.CLIENT
        else -> Environment.SERVER
    }
}
