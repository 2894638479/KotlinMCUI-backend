package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRuntime
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import net.neoforged.fml.ModList
import net.neoforged.fml.common.Mod

/**
 * The loader constructs this once. Discover entries with the actual side, then launch them only
 * when this backend publishes the platform. Window publishes and launches for itself when present.
 * The no-output root stays private to this backend in either case.
 */
@Mod("kotlinmcuibackend")
internal class Entry {
    init {
        DslRuntime.install { Metadata }
        if (ModList.get().isLoaded(WINDOW_MOD_ID)) {
            dslLogger.info("$WINDOW_MOD_ID is installed, so this backend yields the platform to it")
        } else if (DslRuntime.start { HeadlessUtils }) {
            DslRuntime.launch()
            dslLogger.info("headless backend published on ${Metadata.environment}")
        }
        Root.create()
    }

    internal companion object {
        /** The mod that renders into its own window and takes over from this one when present. */
        internal const val WINDOW_MOD_ID = "kotlinmcuiwindow"
    }
}
