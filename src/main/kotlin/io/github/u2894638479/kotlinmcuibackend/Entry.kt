package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRuntime
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import net.minecraftforge.fml.ModList
import net.minecraftforge.fml.common.Mod

/**
 * The headless backend's only entrypoint.
 *
 * Forge constructs it on a client and on a dedicated server alike, so metadata becomes readable
 * here and the runtime is installed immediately. The platform is then published, with this
 * backend's one provider registered, unless the window backend is installed, in which case that
 * mod publishes instead (asking for its id needs nothing but the loader, which is the whole point
 * of this backend being version independent). Mod construction is the earliest point at which
 * both facts hold, and no Minecraft class is touched on the way.
 */
@Mod("kotlinmcuibackend")
internal class Entry {
    init {
        DslRuntime.install { Metadata }
        // Registering the provider is a capability, not a policy: the main root is built from the
        // first registered provider, so this happens whatever publishes the platform.
        DslRuntime.registerProvider(RootProvider)
        // Publishing is the policy half, and it stays with whoever owns the platform: with the
        // window backend installed this one registers and then touches nothing.
        if (ModList.get().isLoaded(WINDOW_MOD_ID)) {
            dslLogger.info("$WINDOW_MOD_ID is installed, so this backend stays headless and silent")
        } else {
            DslRuntime.platformReady { Platform }
            dslLogger.info("headless backend published on ${Metadata.environment}")
        }
    }

    internal companion object {
        /** The mod that renders into its own window and takes over from this one when present. */
        internal const val WINDOW_MOD_ID = "kotlinmcuiwindow"
    }
}
