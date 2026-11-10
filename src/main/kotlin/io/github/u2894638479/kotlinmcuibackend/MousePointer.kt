package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position

/** GLFW exposes one mouse source, without touch ids or pressure. All its buttons share one owner. */
internal class MousePointer(private val dispatch: (PointerEvent) -> Boolean) {
    private val id = PointerId(0)
    private val buttons = LinkedHashSet<PointerButton>()

    fun move(position: Position?, modifiers: KeyModifiers): Boolean =
        if (position == null) cancel()
        else dispatch(PointerEvent.Move(id, PointerKind.MOUSE, position, buttons.toSet(), true, modifiers))

    fun button(index: Int, down: Boolean, position: Position, modifiers: KeyModifiers): Boolean {
        val button = PointerButton.entries.getOrNull(index) ?: return false
        if (down) buttons.add(button) else buttons.remove(button)
        val snapshot = buttons.toSet()
        return dispatch(if (down) PointerEvent.Down(id, PointerKind.MOUSE, position, button, snapshot, true, modifiers)
        else PointerEvent.Up(id, PointerKind.MOUSE, position, button, snapshot, true, modifiers))
    }
    fun leave(): Boolean = dispatch(PointerEvent.Leave(id))
    fun cancel(): Boolean {
        buttons.clear()
        return dispatch(PointerEvent.Cancel(id))
    }
}
