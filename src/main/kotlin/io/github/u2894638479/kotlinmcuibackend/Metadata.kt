package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslBackendMetadata
import io.github.u2894638479.kotlinmcui.backend.Environment
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.loading.FMLEnvironment
import net.minecraftforge.fml.loading.FMLLoader
import net.minecraftforge.fml.loading.FMLPaths

internal object Metadata: DslBackendMetadata {
    override val configDir get() = FMLPaths.CONFIGDIR.get()
    override val gameDir get() = FMLPaths.GAMEDIR.get()
    override val gameVersion get() = FMLLoader.versionInfo().mcVersion
    override val gameLoader get() = "forge"

    /**
     * The real side, not a guess: the entry system filters its hooks by this, so a dedicated
     * server must report [Environment.SERVER] or the server-only entries never run.
     */
    override val environment get() = when (FMLEnvironment.dist) {
        Dist.CLIENT -> Environment.CLIENT
        else -> Environment.SERVER
    }
}
