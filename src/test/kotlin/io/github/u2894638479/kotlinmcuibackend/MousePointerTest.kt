package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import kotlin.test.*

class MousePointerTest {
    @Test fun `GLFW indices normalize into one identity and complete post-change snapshots`() {
        val events = mutableListOf<PointerEvent>()
        val mouse = MousePointer { events += it; true }
        val point = Position(10.5.px, 20.25.px)
        assertTrue(mouse.button(0, true, point, KeyModifiers()))
        assertTrue(mouse.button(1, true, point, KeyModifiers()))
        assertTrue(mouse.button(0, false, point, KeyModifiers()))
        assertTrue(mouse.move(point, KeyModifiers(shift = true)))
        assertTrue(mouse.button(1, false, Position(30.px, 40.px), KeyModifiers()))
        assertEquals(1, events.map { it.id }.distinct().size)
        assertEquals(setOf(PointerButton.PRIMARY, PointerButton.SECONDARY), (events[1] as PointerEvent.Down).buttons)
        assertEquals(setOf(PointerButton.SECONDARY), (events[2] as PointerEvent.Up).buttons)
        assertEquals(0.5f, (events[2] as PointerEvent.Up).pressure)
        assertTrue((events[3] as PointerEvent.Move).modifiers.shift)
        assertEquals(Position(30.px, 40.px), (events[4] as PointerEvent.Up).position)
        assertEquals(0f, (events[4] as PointerEvent.Up).pressure)
    }
    @Test fun `Leave retains buttons and source loss cancels without inventing Up`() {
        val events = mutableListOf<PointerEvent>()
        val mouse = MousePointer { events += it; false }
        val point = Position(1.px, 2.px)
        mouse.button(0, true, point, KeyModifiers())
        mouse.leave()
        mouse.move(point, KeyModifiers())
        assertEquals(setOf(PointerButton.PRIMARY), (events.last() as PointerEvent.Move).buttons)
        mouse.cancel()
        mouse.move(point, KeyModifiers())
        assertTrue(events[3] is PointerEvent.Cancel)
        assertTrue((events.last() as PointerEvent.Move).buttons.isEmpty())
        assertTrue(events.none { it is PointerEvent.Up })
    }
    @Test fun `an unmappable cursor cancels the source before mapping recovers`() {
        val events = mutableListOf<PointerEvent>()
        val mouse = MousePointer { events += it; true }
        val point = Position(10.px, 20.px)
        mouse.button(0, true, point, KeyModifiers())
        mouse.move(null, KeyModifiers())
        mouse.move(point, KeyModifiers())
        assertTrue(events[1] is PointerEvent.Cancel)
        assertTrue((events[2] as PointerEvent.Move).buttons.isEmpty())
        assertEquals(0f, (events[2] as PointerEvent.Move).pressure)
        assertTrue(events.none { it is PointerEvent.Up })
    }
    @Test fun `unsupported native buttons are left to Minecraft`() {
        var calls = 0
        val mouse = MousePointer { calls++; true }
        assertFalse(mouse.button(99, true, Position(0.px, 0.px), KeyModifiers()))
        assertEquals(0, calls)
    }
}
