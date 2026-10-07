package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRuntime
import io.github.u2894638479.kotlinmcui.entry.DslEntryPage
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import net.neoforged.api.distmarker.Dist
import net.neoforged.fml.ModList
import net.neoforged.fml.common.Mod
import net.neoforged.fml.loading.FMLLoader
import net.neoforged.neoforge.client.gui.IConfigScreenFactory

/**
 * The NeoForge entry point.
 *
 * Mod construction is where metadata is readable and the client is not: the backend itself is
 * published later, from the mixin, once the platform can build screens (see MinecraftMixin).
 */
@Mod("kotlinmcuibackend")
internal class Entry {
    init {
        // The mod is also constructed on a dedicated server, where nothing in the DSL is reachable.
        if(FMLLoader.getDist() == Dist.CLIENT) {
            DslRuntime.install { Metadata }
            dslLogger.info("kotlinmcuibackend: installed from the mod constructor")
            ModList.get().getModContainerById("kotlinmcuibackend").ifPresent { container ->
                // The factory only builds its screen when the mod-list button is pressed, long after
                // the backend has been published.
                container.registerExtensionPoint(IConfigScreenFactory::class.java) {
                    IConfigScreenFactory { _, _ -> DefaultBackend.create("DSL Entry") { DslEntryPage() }.screen }
                }
            }
        }
    }
}
