package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRootInput
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.toInt
import io.github.u2894638479.kotlinmcui.text.CodePoints
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import net.minecraft.client.Minecraft
import net.minecraft.client.input.PreeditEvent
import org.lwjgl.glfw.*
import org.lwjgl.glfw.GLFW.*
import kotlin.io.path.Path

/** GLFW key code → [Key] code. Unmapped codes pass through as custom. */
private val glfwToKey = Int2IntOpenHashMap().apply {
    put(GLFW_KEY_ENTER, Key.ENTER.code)
    put(GLFW_KEY_ESCAPE, Key.ESCAPE.code)
    put(GLFW_KEY_BACKSPACE, Key.BACKSPACE.code)
    put(GLFW_KEY_DELETE, Key.DELETE.code)
    put(GLFW_KEY_TAB, Key.TAB.code)
    put(GLFW_KEY_LEFT, Key.LEFT.code)
    put(GLFW_KEY_RIGHT, Key.RIGHT.code)
    put(GLFW_KEY_UP, Key.UP.code)
    put(GLFW_KEY_DOWN, Key.DOWN.code)
    put(GLFW_KEY_HOME, Key.HOME.code)
    put(GLFW_KEY_END, Key.END.code)
    put(GLFW_KEY_PAGE_UP, Key.PAGE_UP.code)
    put(GLFW_KEY_PAGE_DOWN, Key.PAGE_DOWN.code)
    put(GLFW_KEY_INSERT, Key.INSERT.code)
    put(GLFW_KEY_LEFT_SHIFT, Key.LEFT_SHIFT.code)
    put(GLFW_KEY_RIGHT_SHIFT, Key.RIGHT_SHIFT.code)
    put(GLFW_KEY_LEFT_CONTROL, Key.LEFT_CTRL.code)
    put(GLFW_KEY_RIGHT_CONTROL, Key.RIGHT_CTRL.code)
    put(GLFW_KEY_LEFT_ALT, Key.LEFT_ALT.code)
    put(GLFW_KEY_RIGHT_ALT, Key.RIGHT_ALT.code)
    put(GLFW_KEY_LEFT_SUPER, Key.LEFT_SUPER.code)
    put(GLFW_KEY_RIGHT_SUPER, Key.RIGHT_SUPER.code)
    for (c in GLFW_KEY_A..GLFW_KEY_Z) put(c, Key.A.code + (c - GLFW_KEY_A))
    for (c in GLFW_KEY_0..GLFW_KEY_9) put(c, Key.N0.code + (c - GLFW_KEY_0))
    for (c in GLFW_KEY_F1..GLFW_KEY_F25) put(c, Key.F1.code + (c - GLFW_KEY_F1))
}

/** [Key] code → GLFW key code. Unmapped codes pass through as custom. */
private val keyToGlfw = Int2IntOpenHashMap().also { rev ->
    glfwToKey.forEach { k, v -> rev.put(v, k) }
}

/** Translate a GLFW key code to the framework's platform-neutral [Key]. */
private fun glfwKeyToKey(glfwCode: Int) = Key(glfwToKey.getOrDefault(glfwCode, glfwCode))

/** Translate a GLFW modifier bitmask to [KeyModifiers]. */
private fun glfwModsToKeyModifiers(mods: Int) = KeyModifiers(
    shift = (mods and GLFW_MOD_SHIFT) != 0,
    ctrl = (mods and GLFW_MOD_CONTROL) != 0,
    alt = (mods and GLFW_MOD_ALT) != 0,
    superKey = (mods and GLFW_MOD_SUPER) != 0,
    capsLock = (mods and GLFW_MOD_CAPS_LOCK) != 0,
    numLock = (mods and GLFW_MOD_NUM_LOCK) != 0
)

// GLFW pointers are valid only for the duration of their callback. Dispatch synchronously
// on the client thread; let vanilla receive events the DSL could not handle.
private inline fun <T> guarded(what: String, fallback: T, block: () -> T): T =
    try {
        block()
    } catch(e: Exception) {
        dslLogger.error("kotlinmcui failed to handle $what", e)
        fallback
    }

internal object Input : DslRootInput {
    override var mouse = Position(0.px,0.px)
        private set
    override fun isKeyDown(key: Key): Boolean {
        val glfwCode = keyToGlfw.getOrDefault(key.code, key.code)
        return GLFW.glfwGetKey(Minecraft.getInstance().window.handle(), glfwCode) == GLFW_PRESS
    }

    override fun isMouseDown(mouse: Int) =
        GLFW.glfwGetMouseButton(Minecraft.getInstance().window.handle(), mouse) == GLFW_PRESS

    override fun setPreeditArea(rect: Rect) {
        val rect = rect.toInt()
        GLFW.glfwSetPreeditCursorRectangle(Minecraft.getInstance().window.handle(),rect.left,rect.top,rect.width,rect.height)
    }

    private inline val top get() = Root.get().component

    fun register(window: Long) {
        // Touch the key tables here on purpose: a malformed table then fails at startup, where
        // the verification run sees it, instead of inside a callback on the first key press.
        dslLogger.info("input callbacks registered (${glfwToKey.size} keys mapped)")
        var cursorPosCallback: GLFWCursorPosCallbackI? = null
        cursorPosCallback = GLFW.glfwSetCursorPosCallback(window) { window,x,y ->
            val mouse = Position(x.px,y.px)
            this.mouse = mouse
            guarded("a cursor move", Unit) { context(mouse) { top.mouseMove() } }
            cursorPosCallback?.invoke(window,x,y)
        }

        var mouseButtonCallback: GLFWMouseButtonCallbackI? = null
        mouseButtonCallback = GLFW.glfwSetMouseButtonCallback(window) { window,button,action,mods ->
            val result = guarded("a mouse button", false) {
                context(mouse, glfwModsToKeyModifiers(mods)) {
                    when(action) {
                        GLFW_PRESS -> top.mouseDown(MouseButton.from(button))
                        GLFW_RELEASE -> top.mouseUp(MouseButton.from(button))
                        else -> error("unknown mouse action $action")
                    }
                }
            }
            if(!result) mouseButtonCallback?.invoke(window,button,action,mods)
        }

        var scrollCallback: GLFWScrollCallbackI? = null
        scrollCallback = GLFW.glfwSetScrollCallback(window) { window,x,y ->
            val consumed = guarded("a scroll", false) {
                context(mouse) {
                    val remainX = top.mouseScrollHorizontal(x)
                    val remainY = top.mouseScrollVertical(y)
                    remainX == 0.0 && remainY == 0.0
                }
            }
            if(!consumed) scrollCallback?.invoke(window,x,y)
        }

        var dropCallback: GLFWDropCallbackI? = null
        dropCallback = GLFW.glfwSetDropCallback(window) { window,n,ptr ->
            val paths = Array(n) { Path(GLFWDropCallback.getName(ptr,it)) }
            val handled = guarded("a file drop", false) { context(mouse) { top.dropFiles(paths) } }
            if(!handled) dropCallback?.invoke(window,n,ptr)
        }

        var keyCallback: GLFWKeyCallbackI? = null
        keyCallback = GLFW.glfwSetKeyCallback(window) { window,glfwKey,scancode,action,mods ->
            val key = glfwKeyToKey(glfwKey)
            val result = guarded("a key", false) {
                context(glfwModsToKeyModifiers(mods)) {
                    when(action) {
                        GLFW_PRESS,GLFW_REPEAT -> top.keyDown(key,scancode)
                        GLFW_RELEASE -> top.keyUp(key,scancode)
                        else -> error("unknown key action $action")
                    }
                }
            }
            if(!result) keyCallback?.invoke(window,glfwKey,scancode,action,mods)
        }

        var charCallback: GLFWCharCallbackI? = null
        charCallback = GLFW.glfwSetCharCallback(window) { window, codepoint ->
            val handled = guarded("a typed character", false) {
                if (!Character.isValidCodePoint(codepoint)) return@guarded false
                // Only consume the surrogate pair together, never half of an event.
                val chars = Character.toChars(codepoint)
                if (!top.charTyped(chars[0])) return@guarded false
                if (chars.size == 2) top.charTyped(chars[1])
                true
            }
            if (!handled) charCallback?.invoke(window, codepoint)
        }

        var preeditCallback: GLFWPreeditCallbackI? = null
        preeditCallback = GLFW.glfwSetPreeditCallback(window) { window, size, ptr, count, sizes, focused, caret ->
            val handled = guarded("IME preedit", false) {
                val event = PreeditEvent.createFromCallback(size, ptr, count, sizes, focused, caret)
                val blocks = event?.blocks?.map { CodePoints.Const(it) }.orEmpty()
                top.globalPreedit(PreeditInfo(blocks, focused, caret))
                Root.get().preeditUsing
            }
            // Vanilla text boxes still need composition when no DSL editor has focus.
            if (!handled) preeditCallback?.invoke(window, size, ptr, count, sizes, focused, caret)
        }
    }
}
