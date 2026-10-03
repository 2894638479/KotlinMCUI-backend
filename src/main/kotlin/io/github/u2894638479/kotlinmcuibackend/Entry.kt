package io.github.u2894638479.kotlinmcuibackend

import com.terraformersmc.modmenu.api.ConfigScreenFactory
import com.terraformersmc.modmenu.api.ModMenuApi
import io.github.u2894638479.kotlinmcui.backend.DslRuntime
import io.github.u2894638479.kotlinmcui.backend.InternalBackend
import io.github.u2894638479.kotlinmcui.entry.DslEntryPage
import net.fabricmc.api.ClientModInitializer

@InternalBackend
class Entry : ClientModInitializer, ModMenuApi {
    override fun onInitializeClient() {
        // Metadata only reads FabricLoader, so it is safe this early; the backend is
        // not: building it pulls in Renderer, which needs a client that does not exist
        // yet. Platform.ready() publishes the backend once the client is constructed.
        DslRuntime.install { Metadata }
        Verify.init()
    }

    override fun getModConfigScreenFactory() = ConfigScreenFactory {
        DefaultBackend.create("DSL Entry") { DslEntryPage() }.screen
    }
}
