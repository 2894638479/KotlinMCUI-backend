# Primitive input

`Renderer` implements the core `DslRootRenderer` contract with four primitive overloads:

| Overload | Per-vertex input | Length |
|---|---|---|
| `renderQuad(rect, lt, rt, lb, rb)` | destination rect and four corner tints | fixed |
| `renderQuad(..., image, uv)` | same plus a required image and UV rect | fixed |
| `renderTriangles(vertices, colors)` | `x, y` | `2 * colors.size` |
| `renderTriangles(vertices, colors, image)` | `x, y, u, v` | `4 * colors.size` |

The format belongs to the overload. Nothing inspects the image to choose a stride, and an empty or
failed image never turns a textured call into a colour-only one.

## Validation order

1. A triangle list checks `colors.size % 3 == 0` and
   `vertices.size % stride == 0 && vertices.size / stride == colors.size`. This uses division and a
   remainder rather than a multiplication, so the check cannot overflow. A malformed structure throws
   `IllegalArgumentException` before the image is examined or any command is opened, including when
   the image is empty.
2. Both arrays empty is a legal no-op.
3. Positions, UVs and the destination rect must be finite after conversion to
   `Float`. A nonpositive destination width or height, and a nonpositive or nonfinite nominal image
   size, are rejected. A triangle's normalised `u`/`v` is checked too, so a finite UV over an
   extremely small nominal size is skipped rather than recorded as an infinite coordinate. Any bad
   value skips the entire call; the renderer does not draw the good triangles of a partly invalid
   list.
4. The UV rect is normalised against the nominal image size. Negative and out-of-range UVs stay as
   given; they are not clamped and no sampling decision is made here.

`PrimitiveSnapshot` owns the reusable float storage for a quad, its normalised UVs and the image
size. `PrimitiveInput` owns the structure, numeric and texture-resolution checks. Neither allocates
per call, and both are used directly by `Renderer` and by the JVM tests.

## Numeric conversion

Numeric rectangle conversion belongs to this backend, not to core geometry. `RectEdges` reads the
four `Measure` edges once and delivers them to local consumers, so a caller may rewrite a `MutRect`
without changing values already captured for a draw.

- Integer consumers truncate each finite edge toward zero, including negative fractions. The item
  path keeps `Double` edges unchanged, so fractional item placement is not rounded.
- If any edge is unmeasured (`Measure.AUTO`, `Measure.AUTO_MIN`) or otherwise NaN, all four
  converted edges are zero. The blit, tooltip and item paths treat that as an empty rectangle and
  skip their draw; the scissor path still enables a zero scissor, runs and force-submits its block,
  and restores state in `finally`.
- Empty and reversed edges are passed through for the caller to reject; they are not sorted,
  clamped or otherwise repaired. Legacy Kotlin `Double`-to-`Int` saturation and infinity handling
  are preserved rather than replaced by a new validation rule.
- The finite-validation contract of the primitive draw overloads is unchanged; this conversion is
  used only by the platform-consuming legacy paths above.

## Resource states

A textured call resolves the image after its numeric input passed:

- `image.source == null` (empty, or pixels not arrived) draws nothing. `Utils.localImage` returns
  this state while a file is being read and, on a confirmed read failure, switches the holder to the
  platform missing texture.
- `ImageSource.LocalFile` and `ImageSource.Remote` are unsupported by this backend's draw path;
  `Utils.localImage` hands out a registered `ImageSource.Resource` once a local file has loaded.
- A `Resource` string that `ResourceLocation.tryParse` rejects maps to
  `MissingTextureAtlasSprite.getLocation()`.
- A parseable `Resource` id is recorded as-is. If the platform has no texture for it,
  `TextureManager.getTexture` supplies the missing sprite while drawing. The registered object is
  read after the lookup, preserving the fix for a first load that registers a replacement but returns
  the unloaded original.

A confirmed failure therefore keeps the textured geometry, UVs, per-vertex colours and fixed stride;
it never becomes an untextured fill or a grey rectangle. Loading and readiness stay internal.

## Borrowing

`Rect`, `uv`, `MeasureArray` and `ColorArray` are consumed before the call returns. The quad path
copies its edges and UVs into `PrimitiveSnapshot` before recording; the triangle path copies each
vertex into the frame's pooled vertex arrays during recording. The caller may immediately rewrite a
`MutRect` or reuse the typed arrays without changing an already recorded primitive.

## Ordering diagnostics

The triangle order trace reads positions at the stride fixed by the overload. The textured branch
skips its `u, v` pair, so UV values cannot widen or move the traced geometry box. Rendering order,
batching keys, barriers, scissor and replay are unchanged by the input migration.

## Tests and limits

`PrimitiveInputTest` covers both triangle formats and both quad formats through the same helpers the
renderer calls, including malformed lengths, the empty no-op, numeric rejection of the last vertex,
nominal image-size rejection, legal out-of-range UVs, missing-texture mapping, recorded vertex data
and reuse of a `MutRect`/typed arrays after recording. The tests need no OpenGL context.

Rasterisation, texture binding and visual missing-texture output still require a live Minecraft
client; the JVM tests can only assert the decisions and the recorded vertex/UV/colour data that feed
those paths.
