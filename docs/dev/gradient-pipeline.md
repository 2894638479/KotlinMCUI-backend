# Gradient pipeline

The four primitive overloads draw through one private OpenGL program in `GradientPipeline`. Text
continues to use the platform glyph buffers and render types; this document covers colour and
textured primitives only.

## Why a private program

The payload carries a whole quad's four corner colours on every vertex, so one batch can mix
independently tinted quads of the same type key. That does not fit a vanilla vertex format, and a
`ShaderInstance` plus a program JSON would need a resource-reload registration and a Fabric
callback to be present in a packaged mod. The program is therefore compiled from a string constant
held with the renderer: development and production load the same source, and there is no shader
resource to register, reload or resolve.

The program is created on first use and kept for the life of the GL context. Because its source is a
constant, a resource-pack reload cannot change or invalidate it, so it is intentionally retained
across reloads instead of being rebuilt (and the old objects leaked) on every reload. It is deleted
by `GradientPipeline.close()` from a `Minecraft.close()` mixin, before the window and its GL context
are destroyed; the call is idempotent. A failed compile, link or uniform lookup deletes every object
created by that attempt and leaves the handles zero, so the next draw starts from a clean slate.
The GPU harness also closes the pipeline before destroying its hidden context.

## Vertex payload

`GradientMesh` packs one vertex in 25 floats:

| Attribute | Components | Meaning |
|---|---|---|
| `aPosition` | 3 | screen-space position after the pose and any projection |
| `aGradient` | 3 | quad-local `u`, `v` and the corner's original homogeneous weight `w` |
| `aCorner0`..`aCorner3` | 4 × 4 | straight encoded RGBA of the four quad corners |
| `aTexCoord` | 2 | texture coordinate (independent of the gradient coordinate) |
| `aMode` | 1 | quad/triangle and textured bits |

A triangle vertex writes its single colour to `aCorner0` and uses the triangle mode; the other
corners are unused. The buffer is a reused pooled array that grows by doubling, and the recorded
values are copied before a primitive call returns.

## Shader

The vertex shader premultiplies each carried colour (`rgb *= a`) and passes the local gradient
coordinate, the texture coordinate, the four premultiplied corners and the mode. The fragment
shader evaluates the quad field with weights `(1-u)(1-v)`, `u(1-v)`, `(1-u)v`, `uv` from the
interpolated local coordinate, or uses the barycentrically interpolated vertex colour for a
triangle.

A textured source multiplies the premultiplied gradient by the premultiplied texel
(`texel.rgb * texel.a`, `texel.a`). Texture alpha and tint alpha therefore apply once. UV
repetition, cropping, negative coordinates and the texture's own filtering are sampling semantics
only; they do not enter the gradient coordinate.

The vanilla shader colour (`ColorModulator`) is applied in straight space. On the premultiplied
source this is RGB `*= mod.rgb * mod.a` and alpha `*= mod.a`, which is the same operation as
modulating the straight colour before premultiplication.

The output is premultiplied and blends with `ONE, ONE_MINUS_SRC_ALPHA` on **both** RGB and alpha:
`out = source + destination * (1 - source.a)` on all four channels. Minecraft's
`defaultBlendFunc` writes source alpha instead of preserving destination alpha (`ONE, ZERO`), so a
transparent or partially transparent target would not composite correctly; this path sets its own
factors for the duration of the draw.

## Projective transforms

The platform's vertex path is affine: it drops the homogeneous row. While a projective transform
is active the renderer projects each corner itself and records the projected screen position. The
original `w` travels in `aGradient.z`; the vertex shader multiplies the whole clip position by that
weight and lets the rasterizer divide it back out. The projected position is unchanged, while the
gradient coordinate, texture coordinate and colours interpolate at the original surface point, so
the field follows the homography and stays continuous across the internal diagonal.

Nested `withTransform` blocks are composed by a small transform stack. While a projective is
active, **every** nested transform - affine or projective - is composed into it, because the
platform pose is applied after the projection: pushing an inner affine only to the pose would
evaluate `pose * projective` and reverse the nesting. Outside a projective block an affine still
goes to the platform pose. `ProjectiveTransform.concat(other)` means "apply `other` first", so an
outer `P` and inner `A` produce `P * A`, and an outer `A` with inner `P` produce the pose `A` plus
the projective `P`, evaluated as `A * P`.

A corner at or behind the eye has no positive finite `w`. The existing whole-primitive fallback is
kept: a colour quad commits prior work and draws its unprojected rectangle, and a textured or
triangle case keeps its previous unprojected behaviour. The fallback is not a new public policy;
it is the pre-existing eye-plane handling. A triangle list runs its projective preflight before
writing any vertex, so it never records a partial list; after that it emits the whole list with no
projection rather than the valid prefix.

## State model

The draw samples the driver's actual state and restores it in `finally`:

- current program, vertex-array binding and array-buffer binding;
- active texture unit and the unit-0 2D binding;
- blend enable, separate source/destination factors and separate equations;
- depth test, cull face and framebuffer sRGB enablement.

Texture resolution happens before `GradientPipeline.draw` snapshots state. A first
`TextureManager.getTexture` can load and upload an image, changing the current texture binding.
The renderer resolves on unit 0, then restores its binding and the previous active unit through
`RenderSystem`'s cached API. The pipeline itself uses raw GL only and restores those bindings again.
The GPU state test covers non-default active units, programs, VAOs and array buffers; the real
Minecraft texture manager still requires game integration testing.

The pipeline disables depth, culling and `GL_FRAMEBUFFER_SRGB` while drawing. Disabling sRGB
matters: the contract's arithmetic is defined on encoded components, and letting the framebuffer
linearise the write would silently change the blend result. Scissor is deliberately not touched.
Because the original values are restored exactly, `GlStateManager`'s caches describe the same
state after the draw, and a following platform batch sees its own shader, VAO, texture and blend
state again. The draw uses the platform's projection and model-view matrices for the final clip
position, matching the vanilla immediate path.

## Batching and ordering

`typeKeyOf(kind, texture, text)` is unchanged. A run can contain many quads with different corner
colours, many triangle lists, or a mix of both; the per-vertex mode and corner payload cover the
difference, and no per-quad material key or forced submit is introduced. The sorter still sees the
recorded screen-space boxes, and the order it produces is replayed in runs. Text runs still flush
through the platform buffer source. Scissor changes and barriers are unchanged.

## Tests

`GradientContractTest` (ordinary `test` task, no GL) drives the shared emission and checks the
recorded payload, corner freezing, independent bilinear values, texture coordinate independence, the
straight per-vertex triangle payload with its premultiplied reference, and positive-`w`
projection. `PrimitiveInputTest` keeps the input validation coverage.

`GradientGpuTest` is tagged `gpu` and runs only in the separate `testGradientGpu` task. It creates a
hidden GLFW window (`GLFW_VISIBLE = GLFW_FALSE` before creation), requests an OpenGL 3.2 core
context, compiles the actual production shader, builds vertices with the production emitter and
packs them with `GradientMesh`, draws into an RGBA8 offscreen framebuffer, reads the pixels and
compares them with an independent CPU implementation of the contract. If the context cannot be
created, the test fails with the driver error rather than skipping.

The cases cover an opaque non-affine quad (centre plus corners, edges, flip/transpose), alpha-zero
corners with hidden RGB over transparent and opaque targets, the shared diagonal at every pixel,
half-alpha texture times half-alpha tint over opaque blue and a transparent target, non-white and
transparent texels, repeat UV, both triangle overloads, positive-`w` projection, rotation and
shear, both nested transform orders for untextured and textured quads and triangles, overlapping
source-over in both orders, overlapping triangle lists, a mixed quad+triangle mesh drawn once,
scissor, colour modulation, full GL state restoration with a non-default active texture unit,
pipeline close/idempotence/recreation and failed-initialisation recovery. The harness clears with
`RGB*A` so a non-black partial-alpha backdrop is stored premultiplied, and one case checks that
independently. The comparison tolerance is 2/255 per channel; samples are taken at pixel centres
away from repeat seams, and texture filtering in the harness is NEAREST to keep the reference
exact.

The GPU harness prints the vendor, renderer and version once for evidence. On the host this task
was developed on it reported an NVIDIA GeForce RTX 3060 Laptop GPU with OpenGL 3.2.0.

Limits: the GPU test runs one driver and one context; it does not launch Minecraft, so the
platform's own framebuffer and texture manager are not part of the comparison. The eye-plane
fallback, the legacy item blit and the text rasterisation path are not pixel-tested here. The
independent reference assumes NEAREST sampling for the texture cases; interpolation inside a
texture is the texture's own sampler state and is not part of the gradient contract.

A negative control was run during development: removing the vertex-shader premultiplication made
eleven GPU cases fail, including the alpha, texture, overlap, mixed-mesh and both nested-transform
cases. The mutation was reverted and the full `cleanTest build` and `testGradientGpu --rerun-tasks`
runs were repeated on the restored source.
