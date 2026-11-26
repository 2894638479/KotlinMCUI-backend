# Draw reordering

At `a7a7fa2`, the default is to record draw vertices, then replay equal render types together while
preserving declared order for overlapping draws. `-Dkotlinmcui.order.reorder=false` selects the old
immediate and vanilla-buffered paths for diagnosis. That combination can change pixels now that Core
no longer flushes between components. The overlap assertion is on by default with reordering and can
be disabled with `-Dkotlinmcui.order.assert=false`.

## Why the order is not free

`DslScope.render()` draws `children.asReversed()`, so an earlier declaration is painted on top. A
draw may therefore only move across draws it cannot touch. Two draws whose vertex bounds do not
intersect share no pixel, so swapping them cannot change the picture; two that overlap are pinned.

The bounds are the ones the recorded vertices span, which is exact for the triangles this backend
emits (a triangle paints only inside its vertices' box).

## Display list

One draw is one entry: kind (`fill` / `texture` / `text`), a type key, the vertex range it owns, and
its box. Vertices live in parallel `FloatArray`/`IntArray` pools (`vx vy vz vColor vu vv vLightU
vLightV`), so recording a vertex is a handful of stores and no object. Entries, the sort's scratch
arrays and the type table are pooled and grow with required capacity. This avoids per-vertex objects
in ordinary recording. It does not measure all frame allocations or the optional diagnostics.

A type key is what a batch is: equal keys may share one submit. Fill is one key, a texture is one key
per `ResourceLocation`, text is one key per glyph `RenderType`. Keys are assigned per frame by first
appearance (`typeKeyOf`) and survive the barriers below, so the alternation count holds across a
whole frame.

Vertices are recorded **in screen space**: the draw's own `VertexConsumer.vertex(Matrix4f,...)` does
the transformation, so the matrix is never stored with a draw and a replay cannot apply it twice.

## Recording

- `renderQuad` / `fillRect` / `renderDefaultBackground` / `renderButton` / `renderContainer` /
  `renderSlot`: the colour path records six vertices (the two triangles `(lt,rt,lb)` and
  `(rt,rb,lb)`), the textured path records the same split with uv.
- The uniform-colour textured path records the four corners `(i,k) (i,l) (j,l) (j,k)` in
  `GuiGraphics.innerBlit`'s order and replays them as `(0,1,2)` and `(2,3,0)`, which is the split
  mc's own quad index buffer uses.
- `renderTriangles` records its list verbatim.
- Text: the glyph consumer is a recording `VertexConsumer`, so glyph quads take part in the sort.

## Replay

A run is a maximal group of one type key. It becomes one submit: the immediate paths write their own
vertices and call `BufferUploader.drawWithShader`, text goes through
`renderParam.bufferSource.getBuffer(glyphType)` and is submitted by the next run's flush (mc's buffer
source submits the previous batch when the type changes). `count` therefore means "batches that went
out" in both modes.

Text cannot use the immediate path: its shader samples the lightmap and only the text render type
sets that up. The immediate path is chosen for fills and textures because it is exactly the state the
unbatched backend already uses there, which is what keeps the pixels identical - a custom
POSITION_COLOR_TEX render type would also have to reproduce the cull and depth shards.

## Barriers

A barrier replays the list, then lets the draw happen where it was declared.

- `renderItem` and `renderTooltip`: the platform's own drawing, not vertices this backend could move.
- Scissor entry and exit isolate batches under the same raster state. `withScissor` divides the local
  rectangle by GUI scale, truncates it, then calls 1.20.1 `GuiGraphics.enableScissor`. The vanilla
  scissor stack intersects axis-aligned GUI rectangles and does not apply the current pose.
- A perspective projection that puts a corner at or behind the eye (`w <= 0`, or a non-finite
  result): that corner has no screen position, so the draw cannot be given vertices a sorter could
  place. It is drawn immediately after the list is replayed.

The framework no longer has `flush()`: the interface states the order contract instead, and a backend
is free to batch, defer or reorder as long as it renders the same pixels. This display list is mc's way
of meeting that contract - it keeps the declared order for every pair whose pixels touch and reorders
only what cannot be seen.

## Transform and perspective

`vertex(Matrix4f,...)` multiplies the four-vector and drops `w`; `withTransform` keeps a
non-affine transform out of the pose and `renderQuad` projects the corners itself, writing them with
the identity matrix. Both cases therefore end in the same place: the recorded vertices are the bytes
the platform would have written. A perspective does not apply to text (`glyph.render` gets the pose's
own matrix), so recorded text matches what is drawn, but text does not follow a perspective - that
predates this switch.

## Assert

The greedy sorter counts overlapping predecessors per draw and prefers the earliest ready entry
of the current type. It does not solve for the global minimum batch count. The default assertion
recomputes bounds from the recorded vertices and checks the replay position of overlapping pairs.
A violation throws `IllegalStateException` with both draw types and rectangles. Geometry order
assertions complement output checks with native content and actual transparency.

## Measurement

`-Dkotlinmcui.flush.stats=true` prints `FLUSHFRAME count= alts= runs= order= scissors= us=
frame_us=`. `count` records instrumented submissions, `alts` the replay type changes, and `scissors`
the forced submissions at clip transitions. `us` measures the instrumented submit work, including
the replayed batch's flush and draw. `frame_us` measures the host's DSL frame from before tree
build through frame-end replay. Both use a wall clock. `-Dkotlinmcui.order.stats=true` enables the
additional declared-run counts and estimates. These properties are enabled by their presence.

The `a7a7fa2` commit reports 30 stable frames on `TestLayoutPage`, 41→5 submissions, 38→3 type
changes, 1841→421 µs submitting, and a 5116→3306 µs DSL frame median. It also records nine pages with
identical pixels in a private game directory. The paired Core commit `f8d1a91` reports a separate
frame median of 6186→3058 µs with the same submission and type-change counts.
Keep the two receipts separate. This baseline's recent in-client check opened the layout and scroll
pages and scrolled a list. It did not repeat the performance measurements.

## Verifying a picture against a baseline

Two runs of the *same* build do not produce identical pixels on every page: enchanted items render a
time-based glint, and the font atlas packs glyphs in an order that varies with what the game drew
before the page (the title screen's splash text). Text therefore gets different atlas coordinates per
launch, which flips antialiased edge texels. Compare the draw stream (type, vertex count, positions,
colours, light) when a text- or glint-heavy page has to be compared, or compare pages whose glyphs
are already baked. `ImageChops.difference(...).getbbox()` ignores an RGBA difference whose alpha is
zero and reports "identical" for pictures that differ; compare raw buffers.
