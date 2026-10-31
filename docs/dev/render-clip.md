# Precise clipping

`withScissor` and `withTransform` keep their public signatures. A clip is the exact intersection of
the projected scope rectangle with every enclosing clip in output (framebuffer) space; an
axis-aligned integer rectangle is the only fast path that uses the hardware scissor.

## Entry contract

- The scope rectangle is read once, from its current local edges (`left, top, right, bottom`).
  `MutRect` changes made inside the block cannot move the frozen clip.
- Entry freezes the complete local-to-output transform: the active projective first, the platform
  pose (including its `z` terms), the draw's projection/model-view pair, and the viewport. The pose
  plane is restricted to local `z = 0`; all homogeneous `x/y/z/w` contributions remain. The final
  `w` is used for the perspective divide.
- All four projected corners must be finite, the composed 3x3 must have a finite non-zero
  determinant, and every corner must have `w > 0`. The determinant is checked in double precision
  after scaling by the largest matrix entry, so equivalent homogeneous scales (for example
  `1e-5`, `1e-20`, or a tiny affine over a huge local rectangle) are not mistaken for singular
  matrices. There is no absolute determinant cutoff.
- Rectangle edges and extents must be finite and representable as floats. An edge crossing the eye
  plane, a non-finite/singular entry transform, a reversed or zero-size rectangle, an unmeasured
  edge, or a float-overflowing extent makes the scope empty. Its block still executes exactly once,
  but no draw can reach a pixel.

An empty parent stays empty. A nested scope intersects its frozen polygon with the parent's frozen
polygon; inner transforms, rewrites of the original rect, and later scopes cannot move it.

## Polygon and scissor

The CPU polygon grows with the actual number of intersection edges. There is no baked-in vertex
count cutoff or lossy reduction; each distinct intersection is retained subject to JVM memory and
floating-point limits. Sutherland-Hodgman clipping against convex half-planes keeps consecutive
distinct intersections. The test suite exercises intersections with more than 96 edges.

An integer axis-aligned rectangle becomes `GL_SCISSOR_TEST` with half-open pixel semantics.
Fractional and non-axis-aligned coverage uses a stencil polygon; a reflection that still produces
an integer axis-aligned rectangle remains on the scissor path. A bounding box is never used as a
clip: the sorter's rectangle bounds are only a coarse filter for draw ordering, not the visible clip.

## Temporary target and copy-back

A polygon scope needs stencil. The renderer owns one reusable offscreen target, shared by all
nested scopes of the same outer session, and recreated only when destination size or attachment
formats change. It is seeded from the destination's colour and depth, and its colour and depth are
copied back when the outer scope closes. Transparent isolated groups are not created: the temporary
target always starts with the real destination content, so compositing and native blending are
unchanged.

The target uses the source colour format and the closest legal depth/stencil arrangement. When a
depth blit is not legal it falls back to a full-viewport `gl_FragDepth` copy. That shader uses
`texelFetch`, so filtering, wrap, sampler objects and a non-default texture compare mode cannot
corrupt the copied depth. The default framebuffer exposes no reliable attachment formats in core
OpenGL; a precise polygon scope there fails closed with an explicit reason instead of pretending a
colour-only copy preserves depth. Minecraft's GUI target is a texture framebuffer.

## State and lifecycle

Clipping operations restore the GL state they temporarily touch: framebuffer, viewport, scissor
enable plus its box (including while disabled), program/VAO/array buffer, active texture unit and
its binding, stencil front/back funcs, ops, masks and clear value, depth test/func/mask/clear value,
colour mask, and culling. The outer polygon target session restores the state it captured when the
target was activated. Lazy mask/depth program creation snapshots bindings before initialising, so
first use does not leak initialisation bindings. `ClipTarget.create` and its copies also restore
framebuffer, renderbuffer, raster and texture state.

`runClipped` submits before the clip changes and again before restoration. A block exception is
propagated unchanged; a second flush or cleanup exception is attached as suppressed, never allowed
to replace the block's exception. Nested scopes share the target; they never allocate a full target
per scope. The retained target is inactive between outer scopes, and a later scope on a different
destination reuses it only when size and formats match. Tests compare target object identity across
scopes; an equal framebuffer name alone does not prove reuse because GL can recycle names.

## Raster result and native drawing

The stencil mask is rasterised, so edges are hard pixel edges. Floating-point projection, the exact
tessellation of the boundary and GPU rasterisation rules can differ from a CPU reference by a
fraction of a pixel. There is no font antialiasing equality guarantee.

In the mapped Minecraft 1.20.1 sources inspected for this implementation, `GuiGraphics.fill`,
`fillGradient` and `drawString` transform with `pose.last().pose()` and write into its
`MultiBufferSource`; `renderItem` does the same and flushes that source. `RenderType.GUI`,
`GUI_OVERLAY`, `GUI_TEXT_HIGHLIGHT`, and the font `RenderType.text` set shader, texture,
transparency, depth and write-mask state but define no stencil state shard. Consequently the equal-
one stencil test installed by the clip remains effective for font glyphs, backgrounds, decorations
and tooltip background drawing, and those native draws go to the currently bound draw framebuffer
(the owned target). Item internals may change depth/blend state but do not disable stencil.

## Diagnostics

`-Dkotlinmcui.order.verify=true` replays the frozen display list in declared and optimized order and
compares colour and depth. Inside a polygon clip, the verifier snapshots the full raster state
around every seed/copy-back; rebinding the target alone is not enough because a depth copy changes
stencil/depth tests, masks, cull and viewport. This is still a diagnostic of recorded replay, not a
claim that a packaged Minecraft client was exercised pixel-for-pixel.

## Cost and coverage

A polygon scope allocates/reuses an offscreen colour+depth/stencil target the size of the
destination and performs two full-target copies per outer scope, plus one stencil mask draw per
changed polygon. It is deliberately not free; ordinary axis-aligned integer clips stay on the
scissor path and do not create the target.

The JVM suite drives the same projection and intersection code, including legal tiny/large
homogeneous transforms, `z`-dependent entry transforms, mutable rects, failed transforms and more
than 96 half-plane edges against an independent reference. The GPU suite drives the production
pipelines in a hidden OpenGL 3.2 context: diamond/projective/nested clips, seeded colour and depth,
D24, D32F and unsized depth destinations, copy-back after prior content, non-black partial-alpha
backdrops, first-use binding restoration, full state restoration, destination resize/reuse,
consecutive outer scopes, and replay inside a polygon clip. The independent fixture additionally
checks 40 scenes and 4522 samples against a separate half-plane reference. These tests do not claim
pixel equality for live-client font antialiasing or third-party code that rebinds the destination
or disables stencil inside a scope.

The verified GPU environment was NVIDIA GeForce RTX 3060 Laptop GPU, OpenGL 3.2.0, driver 591.86.
