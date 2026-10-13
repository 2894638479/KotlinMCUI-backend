package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslBackendMetadata
import io.github.u2894638479.kotlinmcui.backend.Environment
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.loading.FMLEnvironment
import net.minecraftforge.fml.loading.FMLPaths
import net.minecraftforge.versions.mcp.MCPVersion

internal object Metadata: DslBackendMetadata {
    override val configDir get() = FMLPaths.CONFIGDIR.get()
    override val gameDir get() = FMLPaths.GAMEDIR.get()
    // Deliberately not FMLLoader.versionInfo(): VersionInfo became a record in 1.17, and reaching a
    // record's members would make the Java 8 API surface this module is compiled against impossible
    // to honour. MCPVersion is a plain class with a static String getter on every version this jar
    // claims to support.
    override val gameVersion get() = MCPVersion.getMCVersion()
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
