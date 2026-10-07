package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRuntime
import io.github.u2894638479.kotlinmcui.entry.DslEntryPage
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.ConfigScreenHandler
import net.minecraftforge.fml.ModList
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.loading.FMLEnvironment

@Mod("kotlinmcuibackend")
internal class Entry {
    init {
        // Metadata is readable this early; the backend itself is published once the platform
        // can build screens (see MinecraftMixin), so nothing here may touch the client.
        DslRuntime.install { Metadata }
        if(FMLEnvironment.dist == Dist.CLIENT) {
            // The mod list screen asks the container for its config screen, so the hook has to be
            // registered while the mod is constructed. The container is addressed through ModList
            // rather than ModLoadingContext: the latter's get() is deprecated, and Kotlin for
            // Forge's container only accepts a no-argument mod constructor, so the replacement the
            // deprecation points at (the context injected into the constructor) is not available.
            val container = ModList.get().getModContainerById("kotlinmcuibackend").orElseThrow()
            container.registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory::class.java) {
                ConfigScreenHandler.ConfigScreenFactory { _: Minecraft, _: Screen ->
                    DefaultBackend.create("DSL Entry") { DslEntryPage() }.screen
                }
            }
            dslLogger.info("config screen registered")
        }
    }
}
