# Output scale and coordinates

Core owns the contract; this page records how the Minecraft backend adapts it. See the core
`docs/dev/render-scale.md` for the shared coordinate and `DslRoot.scale` rules.

## Adapter facts

- `root.rect` is the framebuffer in output pixels: `Window.getWidth()/getHeight()`, top-left origin,
  Y down. It is not the GUI-scaled scalar space and not the window's screen size.
- `root.scale` is the native `Window.getGuiScale()`. The frame hook cancels the game's GUI scale with
  the inverse pose, so `1.px` maps to one framebuffer pixel; `1.scaled` uses `root.scale` pixels.
  No other code multiplies by the GUI scale or by a nominal device-pixel ratio.
- GLFW reports cursor positions in window (screen) coordinates. `OutputGeometry.mouse` converts each
  axis independently with `framebuffer / window`, preserving the finite fractional result.
- `Input` retains the raw GLFW sample and projects it through the current ranges on every read. A
  stationary pointer therefore follows a framebuffer/window ratio change without a new callback.

## Initialization and empty output

`Root.create()` builds the root and the backend writes `root.rect` and `root.scale` together at the
start of every frame, before any screen builds or draws. There is no implicit unit scale: a root
that has never been configured rejects a scale read or a frame. A zero-sized window/framebuffer or
an invalid native scale is an empty frame; the backend does not set a fallback scale, and the
previous valid pointer position is kept. The native GUI pose push is paired with a `finally` pop, so
a throwing frame cannot leave the inverse scale on the game's stack.

## Verification

`OutputGeometryTest` drives the production `OutputGeometry`/`OutputCursor` helpers for nonuniform
axis ratios, fractional positions, resize remapping, zero-sized suppression, root configuration and
the actual clip projection. The GPU suite covers the native clipping path.

## Known limitation

These tests exercise the adapter helpers and a hidden synthetic GL context. They do not boot a full
Minecraft client, so a live GUI framebuffer, its real driver attachments, and an interactive
window/framebuffer resize are not part of the automated check. Those cases remain a manual game
integration step for the platform owner.
