package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.platform.NativeImage
import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.backend.DslRootScreenFactory
import io.github.u2894638479.kotlinmcui.backend.DslRootUtils
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageSource
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.px
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import kotlinx.coroutines.*
import net.minecraft.util.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.locale.Language
import net.minecraft.resources.Identifier
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.sounds.SoundEvents
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object Utils: DslPlatformUtils, DslRootUtils {
    // Platform utilities are published before Minecraft creates and starts driving its root.
    override val screenFactory: DslRootScreenFactory<*>?
        get() = Root.active()?.screenFactory

    override fun translate(key: String,vararg args: Any?): String? {
        if(!Language.getInstance().has(key)) return null
        return Language.getInstance().getOrDefault(key,key).let {
            if(args.isEmpty()) it else try {
                return String.format(it,*Array(args.size) { args[it].toString() })
            } catch (_: Exception) { it }
        }
    }

    override val sessionDispatcher = Minecraft.getInstance().asCoroutineDispatcher()

    /** Drawing happens on the game's render thread, and that thread is this root's session thread. */
    override val isOnSessionThread get() = Minecraft.getInstance().isSameThread()

    override suspend fun capture(fileName: String): File? = suspendCancellableCoroutine { continuation ->
        val minecraft = Minecraft.getInstance()
        val file = File(File(minecraft.gameDirectory,"screenshots"),fileName)
        minecraft.execute {
            try {
                // The callback runs once the file is on disk, on the IO worker.
                Screenshot.grab(minecraft.gameDirectory, fileName, minecraft.gameRenderer.mainRenderTarget(), 1) { result ->
                    val success = (result.contents as? TranslatableContents)?.key == "screenshot.success"
                    continuation.resume(file.takeIf { success && it.isFile })
                }
            } catch (e: Throwable) {
                continuation.resumeWithException(e)
            }
        }
    }

    override fun quit(exitCode: Int) {
        val minecraft = Minecraft.getInstance()
        if(exitCode == 0) {
            minecraft.execute { minecraft.stop() }
            return
        }
        // The game's own shutdown always reports success, and a run nobody can gate on is useless,
        // so a failing preview leaves immediately instead.
        dslLogger.error("preview: leaving with code $exitCode")
        System.exit(exitCode)
    }

    override var clipboard by Minecraft.getInstance().keyboardHandler::clipboard
    override fun openUri(uri: String) = Util.getPlatform().openUri(uri)

    override fun playButtonSound() {
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
    }

    override fun narrate(string: String) {
        Minecraft.getInstance().narrator.saySystemNow(string.ifEmpty { return })
    }

    override val isInWorld get() = Minecraft.getInstance().level != null

    // No remote loader: an unavailable image is not an error for a page.
    override fun remoteImage(url: String) = ImageHolder.empty
    override fun reloadRemoteImage(url: String) {}

    private const val IMAGE_CACHE_TTL_NANOS = 60_000_000_000L
    private class CachedImage(
        var lastUsed: Long,
        var holder: ImageHolder = ImageHolder.empty,
        var texture: Identifier? = null,
    )

    private val imageMap = Object2ObjectOpenHashMap<File, CachedImage>()
    private val scope = CoroutineScope(Dispatchers.IO)
    private var nextTexture = 0L

    private fun loadImageFile(file: File): NativeImage? {
        val image = try {
            ImageIO.read(file) ?: throw IOException("Unsupported image")
        } catch (e: IOException) {
            dslLogger.warn("load texture failed: $file", e)
            return null
        }
        val width = image.width
        val height = image.height
        val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        val native = NativeImage(width, height, false)
        for (y in 0 until height) {
            for (x in 0 until width) {
                native.setPixelABGR(x, y, Color.ofARGB(pixels[y * width + x]).abgrInt)
            }
        }
        return native
    }

    override fun localImage(file: File): ImageHolder {
        val now = System.nanoTime()
        imageMap[file]?.let {
            it.lastUsed = now
            return it.holder
        }
        val entry = CachedImage(now)
        imageMap[file] = entry
        scope.launch {
            val native = loadImageFile(file)
            val mc = Minecraft.getInstance()
            mc.execute {
                // A reload or eviction can win the race with decoding. Do not resurrect a stale entry.
                if (imageMap[file] !== entry) {
                    native?.close()
                    return@execute
                }
                entry.lastUsed = System.nanoTime()
                if (native == null) {
                    entry.holder = ImageHolder(ImageSource.Resource("missing"), 16.px, 16.px)
                    return@execute
                }
                val location = Identifier.fromNamespaceAndPath("kotlinmcui", "dynamic/image_${nextTexture++}")
                mc.textureManager.register(location, DynamicTexture({ file.path }, native))
                entry.holder = ImageHolder(ImageSource.Resource(location.toString()), native.width.px, native.height.px)
                entry.texture = location
            }
        }
        return ImageHolder.empty
    }

    override fun reloadLocalImage(file: File) {
        val mc = Minecraft.getInstance()
        mc.execute { imageMap.remove(file)?.texture?.let(mc.textureManager::release) }
    }

    // The map and registered textures belong to the client thread.
    fun sweepLocalImages() {
        if (imageMap.isEmpty()) return
        val now = System.nanoTime()
        val iterator = imageMap.values.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.lastUsed < IMAGE_CACHE_TTL_NANOS) continue
            iterator.remove()
            entry.texture?.let(Minecraft.getInstance().textureManager::release)
        }
    }
}
