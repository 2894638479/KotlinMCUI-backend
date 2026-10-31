# Draw ordering

Ordinary draws record screen-space vertices; invalid projections use the fallback described below. `-Dkotlinmcui.order.reorder=false` preserves the
exact declaration order and merges only adjacent equal type keys. Both modes use the same recording,
clip/native boundaries and replay code; there is no alternate immediate font or texture path.

## Contract and batches

`DslScope.render()` visits children last-to-first: the first declared child is painted on top.
Ordinary alpha blending therefore requires every overlapping pair to keep its declaration order.
Disjoint vertex bounds may exchange places. These bounds are conservative for the triangle geometry
currently emitted; effects which read other framebuffer pixels need additional dependencies.

A batch key is a fill pipeline, a resource texture, or a glyph `RenderType`. These pipelines have fixed
blend/depth/cull behavior. Changing that behavior requires extending the key or adding a barrier.
Vertices, bounds, keys and sort scratch are pooled. Transforms are baked into vertices at recording time.
Text is replayed through its native glyph render type; fills and textures use explicit shaders.
Before binding a resource texture, resolve its registered object after loading. Minecraft's first
lookup of a missing resource can register a replacement but return the unloaded original; a second
lookup retrieves the registered replacement. IDs are not cached across native/reload boundaries.
Both replays run on the render thread without intervening resource updates.

## Ordering cost

The greedy sorter picks the earliest eligible draw of the current type, otherwise the earliest
eligible draw of any type. Each blocked draw watches its earliest undrawn overlapping predecessor;
reverse waiting lists revisit only draws released by the selected predecessor. Searches resume after
that predecessor. Global and per-type ready bitsets preserve the exact stable choice without scanning
all draws for every selection. Conservative bounds over 32 consecutive draws skip disjoint ranges;
a NaN bound disables pruning for its block. Single-type windows and windows sharing a nonempty
intersection already have identity order and bypass dependency scheduling.

Worst-case overlap search is still quadratic within a contiguous window. By default lists of at most
512 draws use one window; larger lists use windows of 128 draws. Draws never cross window boundaries.
This caps predecessor searches at O(n * 128) for large lists while preserving small-page batching.
Equal types can still share a batch across a window boundary. A window is a CPU ordering restriction, not a GPU submit or a visual layer.
Ready storage uses O(t * ceil(w / 64)) words for t frame type keys and window width w;
clearing it costs that amount per window. Current pages use few type keys. A large number of
distinct textures needs separate profiling, especially with the global diagnostic override.

Diagnostic overrides:

- `-Dkotlinmcui.order.window=0`: force one global window.
- `-Dkotlinmcui.order.window=128`: always use windows of at most 128 draws.
- `-Dkotlinmcui.order.reorder=false`: declaration order; ignores window selection.
- `-Dkotlinmcui.order.assert=false`: disable the independent ordering assertion.

The assertion is on by default. It checks the output permutation and window membership first, then
checks every inverted pair within each window. It independently rebuilds each draw's bounds once
from the recorded vertices, then reuses those assertion bounds for pair checks. It does not reuse
sort bounds or block pruning. Pairs which stayed in order need no overlap test.

## Boundaries

Scissor entry/exit commits the list before raster state changes. Items, tooltips and invalid perspective
projections commit prior draws before native/immediate work. The root drains foreign GUI work before
its own drawing interval and drains its own buffers at frame end. The framework has no public `flush()`.
The exact clip contract, native-draw integration, target reuse and state restoration are documented in
[render-clip.md](render-clip.md).

## Pixel verification

Run a real page in one client session:

```sh
JAVA_TOOL_OPTIONS="-Dkotlinmcui.preview=io.github.u2894638479.kotlinmcui.test.TestOrderPage -Dkotlinmcui.preview.capture=true -Dkotlinmcui.order.verify=true" ./gradlew runClient --offline --no-daemon
```

At each nonempty display-list commit, the verifier flushes pending native drawing and copies the main
render target's colour and depth. It replays the frozen list in declaration order, reads RGBA and depth,
restores the starting buffers, then replays the selected optimized order and compares both buffers.
The optimized result remains on screen. Native items/tooltips execute once between these comparisons;
the verifier checks recorded work and its boundaries, not the native renderer's internals.

A mismatch throws, prints differing colour/depth pixel counts and writes reference/reordered PNGs under
`build/reports/draw-order/` in the client's working directory. `ORDERCHECK` reports completed frames,
nonempty segments and compared pixels. Require nonzero segments when accepting a page.

This avoids comparing different animation times, layout evaluations or font atlas allocations.
Verification requires reordering enabled and targets the standard main render target. Readbacks stall
the GPU: do not use a verification run to measure performance. If adding an effect, test its actual
rasterized extent rather than assuming the component layout rectangle bounds it.

## Tests

`./gradlew test --offline` checks seeded streams against an independent integer alpha compositor,
compares complete permutations with the frozen predecessor-count scheduler, and covers bitset/block/
window boundaries, NaN pruning and pooled scratch reuse. Inverting overlapping translucent sheets
is a required negative control.

`PrimitiveInputTest` additionally exercises the recording-side primitive input: fixed `x, y` and
`x, y, u, v` triangle strides, quad splits, malformed lengths, numeric rejection, missing-texture
resolution and reuse of borrowed rects/arrays. The triangle order trace reads positions at the
overload's stride, so textured lists do not fold UV into the traced box. See
[primitive-input.md](primitive-input.md).

`./gradlew benchmarkDrawOrder --offline` compares the frozen and optimized schedulers in one warmed
JVM on disjoint, overlapping and row/background streams. It measures sorting, not complete frames;
batch counts accompany medians and p95. The reference exists only in test sources.

## Performance diagnostics

`-Dkotlinmcui.render.stats=true` enables `RENDERFRAME`: recorded draws/vertices, replay batches,
indexed GL calls, sort/assert/replay CPU microseconds and total root CPU microseconds. It also logs
actual framebuffer/layout sizes and GUI scale; verify these rather than trusting launch arguments.
`RENDERDEVICE` identifies the active OpenGL renderer. `RENDERGPU` reports asynchronous elapsed queries
keyed by CPU frame number. Unsupported, busy or unavailable queries omit samples instead of waiting.
Match samples by frame, discard warmup and report both sample counts and repeated-run variation.

Root CPU includes DSL building, measurement/layout, recording, native drawing, ordering and submission.
`frontend_us` reads the existing build/layout timers of mounted screens built during this root frame,
after closing the measured CPU/GPU intervals. It includes backend font measurements made while
building. Remaining CPU includes framework render traversal and cleanup, so neither this remainder nor
screen `backendRenderTimeMs` is a module-exclusive backend measurement. Screen timing also ends before
root-level deferred replay.

GPU elapsed covers the root command interval, including native work; it is not the entire game's GPU
time or shader busy time. CPU and GPU overlap and must not be added. The optional draw mixin counts
`GlStateManager._drawElements`; direct draws from third-party code are outside its coverage. The mixin
is not loaded without render stats. Legacy `flush.stats` and `order.stats` remain coarse diagnostic
traces; their kind-only estimates and batch counts do not replace GL/GPU measurements.

`TestRenderLoadPage` is a dense synthetic stream. `TestRenderScenesPage` covers navigation, settings,
text, sparse native items, nested clips, a multi-texture gallery, a moving lazy list and colour editors.
It gives each page 650 frames: 200 warmup, 400 samples, then optional capture at 620. Set preview capture
false; `BENCHDONE` marks the end. `kotlinmcui.bench.reverse=true` reverses pages, `bench.scene` pins an
enum case, and `bench.frames=40` shortens a separate pixel check (all keys use the `kotlinmcui.` prefix).
Use `kotlinmcui.bench.capture=true` for screenshots outside sampling.

Profiling must disable both pixel readback and the independent assertion. Repeated 960x640 runs on a
Ryzen 7 5800H / RTX 3060 Laptop show the moving list benefits from global ordering: about 15-16% less
root CPU, 9% less GPU elapsed and median GL calls 32 to 11. Six other pages have the same adaptive/global
call counts; settings use 11 versus 5 with lower global CPU but slightly higher GPU time. These English,
small-texture scenes do not calibrate worst-case behaviour. The 512/128 and assertion defaults remain
unchanged; backend performance work is deferred while the core rendering boundary is reviewed.
