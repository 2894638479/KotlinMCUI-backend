# Draw ordering

The renderer always records screen-space vertices. `-Dkotlinmcui.order.reorder=false` preserves the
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

`./gradlew benchmarkDrawOrder --offline` compares the frozen and optimized schedulers in one warmed
JVM on disjoint, overlapping and row/background streams. It measures sorting, not complete frames;
batch counts accompany medians and p95. The reference exists only in test sources.
