package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslBackendInput
import io.github.u2894638479.kotlinmcui.backend.InternalBackend
import io.github.u2894638479.kotlinmcui.container.TopComponent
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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

@OptIn(InternalBackend::class)
internal object Input : DslBackendInput {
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

    private inline val top get() = TopComponent
    // Taken from Utils rather than DefaultBackend: DefaultBackend's class initializer
    // reads Input's delegating fields, so going through it here would make the two
    // classes initialize each other and leave one of them half-built.
    private val scope = CoroutineScope(Utils.mainDispatcher)

    fun register(window: Long) {
        var cursorPosCallback: GLFWCursorPosCallbackI? = null
        cursorPosCallback = GLFW.glfwSetCursorPosCallback(window) { window,x,y ->
            val mouse = Position(x.px,y.px)
            this.mouse = mouse
            context(mouse) { top.mouseMove() }
            cursorPosCallback!!.invoke(window,x,y)
        }!!

        var mouseButtonCallback: GLFWMouseButtonCallbackI? = null
        mouseButtonCallback = GLFW.glfwSetMouseButtonCallback(window) { window,button,action,mods ->
            scope.launch {
                val result = context(mouse, glfwModsToKeyModifiers(mods)) {
                    when(action) {
                        GLFW_PRESS -> top.mouseDown(MouseButton.from(button))
                        GLFW_RELEASE -> top.mouseUp(MouseButton.from(button))
                        else -> error("unknown mouse action $action")
                    }
                }
                if(!result) mouseButtonCallback!!(window,button,action,mods)
            }
        }

        var scrollCallback: GLFWScrollCallbackI? = null
        scrollCallback = GLFW.glfwSetScrollCallback(window) { window,x,y ->
            scope.launch {
                context(mouse) {
                    val remainX = top.mouseScrollHorizontal(x)
                    val remainY = top.mouseScrollVertical(y)
                    if(remainX != 0.0 || remainY != 0.0) {
                        scrollCallback!!(window,x,y)
                    }
                }
            }
        }

        var dropCallback: GLFWDropCallbackI? = null
        dropCallback = GLFW.glfwSetDropCallback(window) { window,n,ptr ->
            scope.launch {
                val paths = Array(n) { Path(GLFWDropCallback.getName(ptr,it)) }
                context(mouse) {
                    if(!top.dropFiles(paths)) {
                        dropCallback!!(window,n,ptr)
                    }
                }
            }
        }

        var keyCallback: GLFWKeyCallbackI? = null
        keyCallback = GLFW.glfwSetKeyCallback(window) { window,glfwKey,scancode,action,mods ->
            scope.launch {
                val key = glfwKeyToKey(glfwKey)
                val result = context(glfwModsToKeyModifiers(mods)) {
                    when(action) {
                        GLFW_PRESS,GLFW_REPEAT -> top.keyDown(key,scancode)
                        GLFW_RELEASE -> top.keyUp(key,scancode)
                        else -> error("unknown key action $action")
                    }
                }
                if(!result) keyCallback!!(window,glfwKey,scancode,action,mods)
            }
        }

        var charCallback: GLFWCharCallbackI? = null
        charCallback = GLFW.glfwSetCharCallback(window) { window, codepoint ->
            scope.launch {
                if(!Character.isValidCodePoint(codepoint)) {
                    charCallback!!.invoke(window,codepoint)
                    return@launch
                }
                // A supplementary code point is one event but two UTF-16 units, and
                // the framework's text events are char based.
                val chars = String(Character.toChars(codepoint))
                val handled = top.charTyped(chars[0])
                if(handled) for(i in 1 until chars.length) top.charTyped(chars[i])
                if(!handled) {
                    charCallback!!.invoke(window,codepoint)
                }
            }
        }

        var preeditCallback: GLFWPreeditCallbackI? = null
        preeditCallback = GLFW.glfwSetPreeditCallback(window) { window, preeditSize, preeditPtr, blockCount, blockSizesPtr, focusedBlock, caret ->
            val event = PreeditEvent.createFromCallback(preeditSize,preeditPtr,blockCount,blockSizesPtr,focusedBlock,caret)
            val info = PreeditInfo(event?.blocks?.map { CodePoints.Const(it) } ?: emptyList(),focusedBlock, caret)
            top.globalPreedit(info)
            // While a focused component reports a preedit area the framework draws the
            // composition itself; otherwise the platform's own text input must still
            // receive the event.
            if(!top.preeditUsing) {
                preeditCallback!!(window,preeditSize,preeditPtr,blockCount,blockSizesPtr,focusedBlock,caret)
            }
        }

        // Logged so a failure to apply the mixin that calls this is visible in the
        // log rather than showing up as "the game ignores my UI".
        dslLogger.info("input callbacks registered")
    }
}
