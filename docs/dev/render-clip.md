# Precise clipping

`withScissor` and `withTransform` keep their public signatures. A clip is the exact intersection of
the projected scope rectangle with every enclosing clip in output (framebuffer) space. A rectangle
whose pixel-centre coverage is provable uses the hardware scissor, whether its projected edges are
integral or fractional. Everything else uses the exact stencil polygon.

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

## Polygon, rectangle and scissor

The CPU polygon grows with the actual number of intersection edges. There is no baked-in vertex
count cutoff or lossy reduction; each distinct intersection is retained subject to JVM memory and
floating-point limits. Sutherland-Hodgman clipping against convex half-planes keeps consecutive
distinct intersections. The test suite exercises intersections with more than 96 edges.

An axis-aligned rectangle is kept as its exact floating-point edges (`ClipShape.AxisRect`), never
rounded at entry. Later scopes intersect against those edges, so a rotated child is never clipped
against a rounded parent. The one exception is a rectangle whose projected edges are already exact
integers: it keeps the original `ClipShape.Scissor` representation. A projected integer rectangle
whose float edges differ by a few ULPs stays an `AxisRect`, but its scissor conversion is still
subject to the same destination precision guard as other fractional edges.

The rectangle is recognised structurally, not by comparing vertices with a bounding box:
consecutive vertices must share exactly one coordinate bit-for-bit, the four edges must alternate
horizontal and vertical, and the vertices must be the four distinct combinations of two x and two y
values. A bowtie, a repeated corner, a shear or any rotation therefore fails even when its bounding
box is identical; there is no loose bounding-box epsilon that can classify a slightly rotated
square as a scissor.

On a single-sample destination the raster install may replace the mask with `GL_SCISSOR_TEST` when
the integer pixel set is provably identical. A hard single-sample mask covers a pixel exactly when
its centre is inside the rectangle, with the left/top edges inclusive and the right/bottom edges
exclusive, so each edge becomes `ceil(edge - 0.5)`, i.e. `round(edge)` away from a half. Edges within
a guard band of a pixel centre are never converted:

- an edge exactly half-way through a pixel puts the centre on the boundary, where the rasteriser's
  fill rule decides, so exact half-pixel edges and their `nextUp`/`nextDown` neighbours are excluded;
- the guard is at least half a vertex-subpixel unit (`GL_SUBPIXEL_BITS`, floored at four bits),
  never smaller than 1/64 px, plus float round-trip terms for the mask shader's pixel-to-NDC
  conversion and the GL viewport transform back to pixels. The latter grows with the destination
  extent, so a very large framebuffer widens the near-centre band instead of trusting a float NDC
  round trip that cannot be proven.

The 1/64 px floor is what makes `.49` and `.51` edges deterministic across drivers: they are within
0.01 px of the centre and always keep the exact stencil path. `.0`, `.25` and `.75` clear the guard at the tested 1080p and 4K extents. Larger targets can
widen the guard enough to require the stencil path for these edges too. Edges outside the destination are clamped before the
guard is evaluated; geometry is clipped at the viewport, so an off-screen edge cannot change which
destination pixels are covered, and clamping keeps negative or huge finite coordinates from
overflowing the `Int` conversion.

The fast path requires the live destination to have at most one sample. `GL_MULTISAMPLE` is only an
enable: it can be on while the bound images have no sample buffer, so the sample arrangement is read
from the bound draw framebuffer's `GL_SAMPLES`/`GL_SAMPLE_BUFFERS`, never from the enable. That also
covers multisampled texture attachments, whose own target is not queryable as `GL_TEXTURE_2D`. A
truly multisampled destination keeps the pre-existing stencil path, which resolves through the
single-sample owned target; this is not a claim of multisample edge coverage, and MSAA is neither
enabled nor disabled by the clip engine. A proven
empty pixel set (for example a 0.3 px wide rectangle) installs a 0x0 scissor: the block still runs
exactly once and the shape keeps its exact geometry for later intersections.

A reflection that still produces an axis-aligned rectangle remains on the scissor path. A bounding
box is never used as a clip: the sorter's rectangle bounds are only a coarse filter for draw
ordering, not the visible clip.

## Temporary target and copy-back

A stencil scope needs the target. The owned target is created only when the install actually uses a
mask: a fractional rectangle whose scissor is proven neither allocates nor seeds one. The renderer
owns one reusable offscreen target, shared by all nested scopes of the same outer session, and
recreated only when destination size or attachment formats change. It is seeded from the
destination's colour and depth, and its colour and depth are copied back when the outer scope
closes. Transparent isolated groups are not created: the temporary target always starts with the
real destination content, so compositing and native blending are unchanged.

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

Each scope records its logical shape and its raster strategy separately. Ending a mask scope
reinstalls the nearest enclosing mask (or clears the stencil when there is none) and restores the
scope's entry scissor; a scissor-only scope leaves the stencil image untouched. A fractional
rectangle nested inside a masked parent is an additional scissor constraint on top of the mask,
which is exact because both are hard pixel sets. A mask scope that closes under a scissor parent
must not leave the stencil test enabled for later draws in that parent.

## Raster result and native drawing

The stencil mask is rasterised, so edges are hard pixel edges. The fractional scissor is the
integer pixel set of the same pixel-centre rule. Away from the guard band the two are identical by
construction; inside the guard band the mask is authoritative. Either way there is no coverage
smoothing or antialiasing, and no claim that floating-point projection or GPU tessellation equals a
CPU reference by a fraction of a pixel. There is no font antialiasing equality guarantee.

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

A mask scope allocates/reuses an offscreen colour+depth/stencil target the size of the destination
and performs two full-target copies per outer scope, plus one stencil mask draw per changed polygon.
It is deliberately not free. Integral axis-aligned clips and fractional axis-aligned clips whose
edges clear the guard stay on the scissor path and do not create the target: their cost is the same
scissor enable/box/disable sequence as before. Ambiguous fractional edges (`.5`, `.49`/`.51`, their
`nextUp`/`nextDown` neighbours), rotated and sheared shapes, and every mask pay the target cost.

The JVM suite drives the same projection, intersection, rectangle recognition and pixel-set
conversion, including legal tiny/large homogeneous transforms, `z`-dependent entry transforms,
mutable rects, failed transforms, more than 96 half-plane edges against an independent reference,
fractional parents intersected with rotated children, tiny/negative/overflowing rectangles, near-axis
rotations and shears, bowties and repeated corners, and the half-pixel guard sweep. The GPU suite
drives the production pipelines in a hidden OpenGL 3.2 context: diamond/projective/nested clips,
seeded colour and depth, D24, D32F and unsized depth destinations, copy-back after prior content,
non-black partial-alpha backdrops, first-use binding restoration, full state restoration,
destination resize/reuse, consecutive outer scopes, replay inside a polygon clip, the fractional
scissor against both the pixel-centre rule and a directly installed stencil mask on real edge
pixels, subpixel-sized clips, an offset viewport, fractional/mask nesting in both orders, and a
multisampled destination refusing the scissor fast path. The independent fixture additionally checks
40 scenes and 4522 samples against a separate half-plane reference. These tests do not claim pixel
equality for live-client font antialiasing or third-party code that rebinds the destination or
disables stencil inside a scope.

The verified GPU environment was NVIDIA GeForce RTX 3060 Laptop GPU, OpenGL 3.2.0, driver 591.86,
`GL_SUBPIXEL_BITS` 8 (so the 1/64 px floor, not the subpixel term, governs the guard there).
