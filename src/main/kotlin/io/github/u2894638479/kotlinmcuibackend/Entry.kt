package io.github.u2894638479.kotlinmcuibackend

import com.terraformersmc.modmenu.api.ConfigScreenFactory
import com.terraformersmc.modmenu.api.ModMenuApi
import io.github.u2894638479.kotlinmcui.backend.InternalBackend
import io.github.u2894638479.kotlinmcui.backend.dslBackendProvider
import io.github.u2894638479.kotlinmcui.backend.dslMetadataProvider
import io.github.u2894638479.kotlinmcui.entry.DslEntryLoader
import io.github.u2894638479.kotlinmcui.entry.DslEntryPage
import net.fabricmc.api.ClientModInitializer

@InternalBackend
class Entry : ClientModInitializer, ModMenuApi {
    override fun onInitializeClient() {
        // Metadata is readable from the very first moment, unlike the backend itself:
        // building DefaultBackend pulls in Renderer, which needs a platform that is
        // not up yet this early.
        dslMetadataProvider = { Metadata }
        dslBackendProvider = { DefaultBackend }
        DslEntryLoader.init(Metadata.environment)
        Verify.init()
    }

    override fun getModConfigScreenFactory() = ConfigScreenFactory {
        DefaultBackend.create("DSL Entry") { DslEntryPage() }.screen
    }
}