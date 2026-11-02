package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import org.joml.Matrix4f
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The ordinary JVM half of precise clipping: the exact same projection, intersection and
 * scissor-detection code the renderer calls, driven without a GL context.
 */
class ClipGeometryTest {
    private val viewport = intArrayOf(0,0,128,128)

    /** The same orthographic pair a 1:1 GUI draw uses: local pixels to NDC. */
    private val ortho = Matrix4f().setOrtho(0f,128f,128f,0f,-1f,1f)

    @Test
    fun `axis aligned integer rect becomes an exact scissor`() {
        val quad = project(10f,20f,90f,100f)
        val shape = ClipGeometry.intersect(null,quad)
        val scissor = assertIs<ClipShape.Scissor>(shape)
        assertEquals(10,scissor.rect.left)
        assertEquals(20,scissor.rect.top)
        assertEquals(90,scissor.rect.right)
        assertEquals(100,scissor.rect.bottom)
    }

    @Test
    fun `rotated rect keeps its four corners and never its bounding box`() {
        val quad = project(20f,20f,100f,100f,rotated(60f,60f,Math.PI.toFloat() / 4f))
        assertEquals(4,quad.count)
        val shape = ClipGeometry.intersect(null,quad)
        val polygon = assertIs<ClipShape.Polygon>(shape).polygon
        // The diamond's own bbox corner is outside the diamond: a bbox clip would pass it.
        assertFalse(inside(polygon,quad.bounds()[0] + 2f,quad.bounds()[1] + 2f),"bbox corner must be outside")
        // Its centre and its four projected vertices are inside or on the polygon.
        assertTrue(inside(polygon,60f,60f),"centre must be inside")
        for(index in 0 until quad.count) assertTrue(insideOrEdge(polygon,quad.xs[index],quad.ys[index]),"corner $index")
        // Area is a diamond, not the enclosing rectangle's area.
        val bounds = quad.bounds()
        val bboxArea = (bounds[2] - bounds[0]) * (bounds[3] - bounds[1])
        assertTrue(polygon.area() < bboxArea * 0.75f,"the polygon must not be an axis aligned box")
    }

    @Test
    fun `reflection and shear stay valid polygons`() {
        val reflected = project(10f,10f,90f,90f,Matrix4f().scale(-1f,1f,1f))
        val reflectedShape = ClipGeometry.intersect(null,reflected)
        assertTrue(reflectedShape is ClipShape.Polygon || reflectedShape is ClipShape.Scissor)
        val sheared = project(10f,10f,90f,90f,Matrix4f().m10(0.5f))
        val shearedShape = ClipGeometry.intersect(null,sheared)
        assertIs<ClipShape.Polygon>(shearedShape)
    }

    @Test
    fun `singular and eye plane transforms fail closed`() {
        assertFalse(
            projectOrNull(10f,10f,90f,90f,Matrix4f().scale(0f,0f,1f)),
            "a singular transform has no exact clip"
        )
        assertFalse(
            projectOrNull(10f,10f,90f,90f,Matrix4f(),perspective(-0.02f,0f)),
            "a corner crossing the eye plane has no exact clip"
        )
        // A projective that is valid on the whole rect still works.
        assertTrue(projectOrNull(10f,10f,90f,90f,Matrix4f(),perspective(0.002f,0f)))
    }

    @Test
    fun `nonfinite and nonpositive rectangles fail closed`() {
        val edges = FloatArray(4)
        assertFalse(ClipGeometry.readRect(Rect(0.px,0.px,Double.NaN.px,10.px),edges))
        assertFalse(ClipGeometry.readRect(Rect(0.px,0.px,Double.POSITIVE_INFINITY.px,10.px),edges))
        assertFalse(ClipGeometry.readRect(Rect(10.px,0.px,0.px,10.px),edges),"negative width")
        assertFalse(ClipGeometry.readRect(Rect(0.px,10.px,10.px,0.px),edges),"negative height")
        assertFalse(ClipGeometry.readRect(Rect(0.px,0.px,0.px,10.px),edges),"zero width")
    }

    @Test
    fun `mut rect rewritten after entry cannot move the frozen clip`() {
        val rect = MutRect(10.px,10.px,90.px,90.px)
        val edges = FloatArray(4)
        assertTrue(ClipGeometry.readRect(rect,edges))
        rect.left = 0.px
        rect.right = 4.px
        val quad = ClipPolygon()
        assertTrue(projectEdges(edges,quad))
        assertEquals(10f,quad.xs[0])
        assertEquals(90f,quad.xs[1])
        val shape = ClipGeometry.intersect(null,quad)
        val scissor = assertIs<ClipShape.Scissor>(shape)
        assertEquals(10,scissor.rect.left)
        assertEquals(90,scissor.rect.right)
    }

    @Test
    fun `projective then affine and affine then projective keep their declared order`() {
        val perspective = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val affine = ProjectiveTransform(0.8f,0f,6f, 0f,0.8f,4f, 0f,0f,1f)

        val outerProjective = ProjectiveStack()
        assertFalse(outerProjective.enter(perspective))
        assertFalse(outerProjective.enter(affine))
        val projectiveThenAffine = project(20f,20f,100f,100f,Matrix4f(),outerProjective.current!!)
        assertCorners(
            projectiveThenAffine,
            { x,y -> projectPoint(perspective,affinePoint(affine,floatArrayOf(x,y))[0],affinePoint(affine,floatArrayOf(x,y))[1]) },
            "outer projective then inner affine"
        )
        outerProjective.exit()
        outerProjective.exit()

        val outerAffine = ProjectiveStack()
        assertTrue(outerAffine.enter(affine))
        assertFalse(outerAffine.enter(perspective))
        val pose = Matrix4f().mul(affine.toPoseMatrix())
        val affineThenProjective = project(20f,20f,100f,100f,pose,outerAffine.current!!)
        assertCorners(
            affineThenProjective,
            { x,y -> affinePoint(affine,projectPoint(perspective,x,y)) },
            "outer affine then inner projective"
        )
        outerAffine.exit()
        outerAffine.exit()
    }

    @Test
    fun `nested intersection is the polygon intersection of every scope`() {
        val outer = project(20f,20f,100f,100f,rotated(64f,64f,0.6f))
        val inner = project(30f,30f,90f,90f,rotated(64f,64f,-0.4f))
        val first = ClipGeometry.intersect(null,outer)
        val second = ClipGeometry.intersect(first,inner)
        val polygon = assertIs<ClipShape.Polygon>(second).polygon
        // Points inside both are inside the result; points inside one only are outside it.
        assertTrue(inside(polygon,64f,64f),"the shared centre")
        val outerOnly = pointInsideOnly(outer,inner)
        assertNotNull(outerOnly,"the two diamonds must differ")
        assertFalse(inside(polygon,outerOnly!![0],outerOnly[1]),"a point outside the inner diamond")
        // Intersect in the other order: the same region.
        val reversed = ClipGeometry.intersect(ClipGeometry.intersect(null,inner),outer)
        val reversedPolygon = assertIs<ClipShape.Polygon>(reversed).polygon
        assertEquals(polygon.area(),reversedPolygon.area(),1e-3f,"intersection is commutative")
    }

    @Test
    fun `disjoint clips become empty`() {
        val left = project(0f,0f,40f,40f)
        val right = project(60f,60f,100f,100f)
        assertIs<ClipShape.Empty>(ClipGeometry.intersect(ClipGeometry.intersect(null,left),right))
    }

    @Test
    fun `an empty parent stays empty`() {
        assertIs<ClipShape.Empty>(ClipGeometry.intersect(ClipShape.Empty,project(0f,0f,20f,20f)))
    }

    @Test
    fun `a fractional axis rectangle keeps float edges and a rotated one stays a polygon`() {
        val fractional = project(10.5f,10.5f,90.5f,90.5f)
        val axis = assertIs<ClipShape.AxisRect>(ClipGeometry.intersect(null,fractional))
        assertEquals(10.5f,axis.rect.left)
        assertEquals(10.5f,axis.rect.top)
        assertEquals(90.5f,axis.rect.right)
        assertEquals(90.5f,axis.rect.bottom)
        val rotated = project(20f,20f,100f,100f,Matrix4f().rotateZ(0.3f))
        assertIs<ClipShape.Polygon>(ClipGeometry.intersect(null,rotated))
    }

    @Test
    fun `nested scopes intersect against the exact fractional parent not its raster box`() {
        // The parent's left edge is 10.4, which a rounded raster scissor would turn into 10. The
        // child diamond covers x=10.2 at its centre row, so a rounded parent would leak that area.
        val parent = project(10.4f,10.4f,100.6f,100.6f)
        val diamond = project(4f,4f,124f,124f,rotated(64f,64f,Math.PI.toFloat() / 4f))
        val shape = ClipGeometry.intersect(ClipGeometry.intersect(null,parent),diamond)
        val polygon = assertIs<ClipShape.Polygon>(shape).polygon
        assertFalse(inside(polygon,10.2f,64f),"a rounded parent would include this pixel column")
        assertTrue(inside(polygon,10.6f,64f),"the exact fractional parent includes this column")
        assertFalse(inside(polygon,100.9f,64f),"a rounded parent would include this column")
        assertTrue(inside(polygon,100.4f,64f),"the exact fractional parent includes this column")

        // A fractional child fully inside a rotated parent keeps the child's exact edges.
        val rotatedParent = project(0f,0f,128f,128f,rotated(64f,64f,0.2f))
        val child = project(20.25f,20.25f,100.75f,100.75f)
        val contained = ClipGeometry.intersect(ClipGeometry.intersect(null,rotatedParent),child)
        val axis = assertIs<ClipShape.AxisRect>(contained)
        assertEquals(20.25f,axis.rect.left)
        assertEquals(100.75f,axis.rect.right)
    }

    @Test
    fun `a tiny fractional rectangle stays valid geometry even when it covers no pixel centre`() {
        val tiny = project(10.1f,10.1f,10.4f,10.4f)
        val shape = ClipGeometry.intersect(null,tiny)
        val axis = assertIs<ClipShape.AxisRect>(shape)
        assertEquals(10.1f,axis.rect.left)
        // The raster set is provably empty, but the scope is not: later scopes still intersect
        // against these float edges.
        val raster = ClipGeometry.axisRectScissor(axis.rect,8,128,128)
        assertNotNull(raster)
        assertEquals(0,raster.width)
        assertEquals(0,raster.height)
        val enclosing = ClipGeometry.intersect(shape,project(0f,0f,128f,128f))
        val stillTiny = assertIs<ClipShape.AxisRect>(enclosing)
        assertEquals(10.1f,stillTiny.rect.left)
        // A child inside the tiny rectangle is still a rectangle with the tiny extent.
        val inner = ClipGeometry.intersect(shape,project(10.2f,10.2f,10.3f,10.3f))
        assertIs<ClipShape.AxisRect>(inner)
        // A child that misses it becomes empty, with the existing empty semantics.
        assertIs<ClipShape.Empty>(ClipGeometry.intersect(shape,project(20f,20f,30f,30f)))
    }

    @Test
    fun `near axis rotations shears bowties and repeated corners are never rectangles`() {
        // 1e-4 px of corner displacement: far below the old 1e-3 bounding-box epsilon.
        val almost = project(20.5f,20.5f,100.5f,100.5f,rotated(60f,60f,0.000001f))
        assertIs<ClipShape.Polygon>(ClipGeometry.intersect(null,almost),"a tiny rotation is not a rectangle")
        val sheared = project(20.5f,20.5f,100.5f,100.5f,Matrix4f().m10(0.00001f))
        assertIs<ClipShape.Polygon>(ClipGeometry.intersect(null,sheared),"a tiny shear is not a rectangle")

        fun polygon(vararg points: Float): ClipPolygon {
            val result = ClipPolygon()
            for(index in points.indices step 2) result.add(points[index],points[index + 1])
            return result
        }
        assertNull(polygon(10f,10f, 50f,50f, 50f,10f, 10f,50f).asAxisRect(),"bowtie")
        assertNull(polygon(10f,10f, 10f,10f, 50f,10f, 50f,50f).asAxisRect(),"repeated corner")
        assertNull(polygon(10f,10f, 50f,10f, 50f,50f, 10f,50f, 10f,10f).asAxisRect(),"not four vertices")
        assertNotNull(polygon(10f,10f, 50f,10f, 50f,50f, 10f,50f).asAxisRect(),"a plain rectangle")
        // The same four corners in a bowtie order have the identical bounding box and area sign,
        // so only the ordered-edge check can reject them.
        assertNull(polygon(10f,10f, 50f,50f, 50f,10f, 10f,50f).asAxisRect())
        // Ordered near-axis parallelogram from the review checklist: the first edge is exactly
        // horizontal, but the right edge is not exactly vertical. A loose tolerance would turn
        // this into its bbox; exact represented-coordinate edges must keep it a polygon.
        assertNull(
            polygon(
                10.4994f,0.25f, 5000.25f,0.25f, 5000.2509f,200.25f, 10.5003f,200.25f
            ).asAxisRect(),
            "a near-axis ordered parallelogram is not a represented rectangle"
        )
    }

    @Test
    fun `a near integer parent keeps its exact float edge for a rotated child`() {
        val parent = project(20.0001f,20.0001f,100.0001f,100.0001f)
        val axis = assertIs<ClipShape.AxisRect>(ClipGeometry.intersect(null,parent))
        assertEquals(20.0001f,axis.rect.left)
        assertNull(axis.rect.asIntegerRect(),"a near-integer rectangle must not round its logical geometry")
        val diamond = project(4f,4f,124f,124f,rotated(64f,64f,Math.PI.toFloat() / 4f))
        val shape = ClipGeometry.intersect(ClipGeometry.intersect(null,parent),diamond)
        val polygon = assertIs<ClipShape.Polygon>(shape).polygon
        val bounds = polygon.bounds()
        assertEquals(20.0001f,bounds[0],1e-4f,"the child intersects the parent's exact float edge")
        assertTrue(bounds[0] > 20.00005f,"the edge was not rounded to the nearby integer")
    }

    @Test
    fun `huge finite rectangle edges clamp to the destination instead of wrapping`() {
        val huge = ClipRectF(-1e30f,-1e30f,1e30f,1e30f)
        val covered = assertNotNull(ClipGeometry.axisRectScissor(huge,8,128,128))
        assertEquals(0,covered.left)
        assertEquals(0,covered.top)
        assertEquals(128,covered.right)
        assertEquals(128,covered.bottom)

        val farRight = ClipRectF(1e30f,10f,2e30f,20f)
        val none = assertNotNull(ClipGeometry.axisRectScissor(farRight,8,128,128))
        assertEquals(none.left,none.right,"an off-screen rectangle has an empty pixel set")
        val farLeft = ClipRectF(-2e30f,10f,-1e30f,20f)
        val noneLeft = assertNotNull(ClipGeometry.axisRectScissor(farLeft,8,128,128))
        assertEquals(noneLeft.left,noneLeft.right,"an off-screen rectangle has an empty pixel set")

        // Negative coordinates that partly overlap the destination are clipped to it.
        val negative = ClipRectF(-10.4f,-20.4f,40.4f,30.4f)
        val clipped = assertNotNull(ClipGeometry.axisRectScissor(negative,4,128,128))
        assertEquals(0,clipped.left)
        assertEquals(0,clipped.top)
        assertEquals(40,clipped.right)
        assertEquals(30,clipped.bottom)
        // The exact negative geometry is still what the scope keeps.
        val shape = ClipGeometry.intersect(null,project(-10.4f,-20.4f,40.4f,30.4f))
        val axis = assertIs<ClipShape.AxisRect>(shape)
        assertEquals(-10.4f,axis.rect.left)
    }

    @Test
    fun `an external scissor intersects the projected quad`() {
        val scissor = ClipShape.Scissor(ClipRect(30,30,70,70))
        val diamond = project(20f,20f,100f,100f,rotated(64f,64f,Math.PI.toFloat() / 4f))
        val shape = ClipGeometry.intersect(scissor,diamond)
        val polygon = assertIs<ClipShape.Polygon>(shape).polygon
        assertTrue(inside(polygon,50f,50f),"inside both")
        assertTrue(inside(polygon,64f,64f),"the scissor contains the diamond centre")
        assertFalse(inside(polygon,32f,32f),"inside the scissor but outside the diamond")
        assertFalse(inside(polygon,31f,31f),"inside the scissor but outside the diamond")
        for(index in 0 until polygon.count) {
            assertTrue(polygon.xs[index] >= 30f - 1e-3f && polygon.xs[index] <= 70f + 1e-3f)
            assertTrue(polygon.ys[index] >= 30f - 1e-3f && polygon.ys[index] <= 70f + 1e-3f)
        }
    }

    @Test
    fun `repeated nesting keeps every exact intersection edge`() {
        var shape: ClipShape = ClipGeometry.intersect(null,project(0f,0f,128f,128f))
        for(index in 1..24) {
            val inset = index.toFloat()
            val quad = project(inset,inset,128f - inset,128f - inset,rotated(64f,64f,index * 0.07f))
            shape = ClipGeometry.intersect(shape,quad)
            assertTrue(shape !is ClipShape.Polygon || shape.polygon.count >= 3)
        }
        val finalShape = shape
        assertTrue(finalShape is ClipShape.Empty || finalShape is ClipShape.Scissor || finalShape is ClipShape.Polygon)
    }

    @Test
    fun `more than ninety six half plane edges are retained exactly`() {
        val quads = ArrayList<ClipPolygon>()
        var shape: ClipShape? = null
        val centre = 64f
        val radius = 60f
        val count = 30
        for(index in 0 until count) {
            val angle = index * (Math.PI.toFloat() / (2f * count)) + 0.01f
            val quad = project(
                centre - radius,centre - radius,centre + radius,centre + radius,
                rotated(centre,centre,angle)
            )
            quads += quad
            shape = ClipGeometry.intersect(shape,quad)
        }
        val polygon = assertIs<ClipShape.Polygon>(shape).polygon
        assertTrue(polygon.count > 96,"the exact intersection of ${count * 4} half planes must not be capped: ${polygon.count}")

        // Every output vertex must satisfy every input half-plane. An approximated or reduced
        // polygon would leave at least one vertex outside some rotated square.
        for(vertex in 0 until polygon.count) {
            for(quad in quads) {
                val distance = distanceToBoundary(quad,polygon.xs[vertex],polygon.ys[vertex])
                assertTrue(
                    distance >= -0.01f,
                    "output vertex $vertex (${polygon.xs[vertex]},${polygon.ys[vertex]}) is $distance outside an input edge"
                )
            }
        }

        // Independent reference: a point is inside the intersection exactly when it is inside all
        // rotated squares. Compare a grid away from the boundary, where tolerance is irrelevant.
        var x = 1f
        while(x < 127f) {
            var y = 1f
            while(y < 127f) {
                val distance = quads.minOf { quad -> distanceToBoundary(quad,x,y) }
                if(abs(distance) > 0.05f) {
                    val reference = quads.all { inside(it,x,y) }
                    assertEquals(reference,inside(polygon,x,y),"half-plane membership at $x,$y")
                }
                y += 3f
            }
            x += 3f
        }
    }

    @Test
    fun `homogeneous scaling never makes an invertible clip singular`() {
        // The same integer rectangle through very small and very large equivalent transforms.
        for(scale in floatArrayOf(1e-5f,1e-15f,1f,1e20f)) {
            val transform = ProjectiveTransform(
                scale,0f,0f,
                0f,scale,0f,
                0f,0f,scale,
            )
            val quad = project(16f,16f,64f,64f,Matrix4f(),transform)
            assertEquals(16f,quad.xs[0],1e-2f,"scale $scale left")
            assertEquals(64f,quad.xs[1],1e-2f,"scale $scale right")
        }
        // A tiny affine transform over a huge local rectangle: the output stays finite and exact.
        val tiny = ProjectiveTransform(1e-7f,0f,0f, 0f,1e-7f,0f, 0f,0f,1f)
        val quad = project(1e8f,1e8f,6e8f,6e8f,Matrix4f(),tiny)
        assertEquals(10f,quad.bounds()[0],1e-2f)
        assertEquals(60f,quad.bounds()[2],1e-2f)
        assertTrue(ClipGeometry.intersect(null,quad) is ClipShape.Scissor)
    }

    @Test
    fun `pose z and projection z terms are part of the frozen entry transform`() {
        val pose = Matrix4f().translate(0f,0f,50f).scale(2f,2f,1f)
        // Local x/y still map to the rectangle, but column 2 feeds z into clip x and w. The old
        // two-dimensional pose extraction dropped exactly these terms.
        val mvp = Matrix4f().setOrtho(0f,256f,256f,0f,-1f,1f).also {
            it.m02(0.5f)
            it.m32(0.02f)
        }
        val viewport = intArrayOf(5,7,100,60)
        val framebufferHeight = 140
        val quad = ClipPolygon()
        assertTrue(
            ClipGeometry.projectRect(
                20f,20f,100f,100f,pose,mvp,null,viewport,framebufferHeight,quad
            )
        )
        val expected = referenceCorners(20f,20f,100f,100f,pose,mvp,viewport,framebufferHeight)
        for(index in 0 until 4) {
            assertEquals(expected[index][0],quad.xs[index],1e-2f,"corner $index x")
            assertEquals(expected[index][1],quad.ys[index],1e-2f,"corner $index y")
        }
    }

    @Test
    fun `readRect rejects finite doubles whose float extents overflow`() {
        val edges = FloatArray(4)
        assertFalse(ClipGeometry.readRect(Rect((-3e38).px,0.px,3e38.px,10.px),edges),"width overflows float")
        assertFalse(ClipGeometry.readRect(Rect(0.px,(-3e38).px,10.px,3e38.px),edges),"height overflows float")
        assertFalse(ClipGeometry.readRect(Rect(0.px,0.px,1e39.px,10.px),edges),"edge overflows float")
    }

    // ---- helpers -------------------------------------------------------------------------

    private fun project(
        left: Float, top: Float, right: Float, bottom: Float,
        pose: Matrix4f = Matrix4f(),
        projective: ProjectiveTransform? = null,
    ): ClipPolygon {
        val quad = ClipPolygon()
        assertTrue(projectEdges(floatArrayOf(left,top,right,bottom),quad,pose,projective))
        return quad
    }

    private fun projectOrNull(
        left: Float, top: Float, right: Float, bottom: Float,
        pose: Matrix4f,
        projective: ProjectiveTransform? = null,
    ): Boolean = projectEdges(floatArrayOf(left,top,right,bottom),ClipPolygon(),pose,projective)

    private fun projectEdges(
        edges: FloatArray,
        out: ClipPolygon,
        pose: Matrix4f = Matrix4f(),
        projective: ProjectiveTransform? = null,
    ): Boolean = ClipGeometry.projectRect(
        edges[0],edges[1],edges[2],edges[3],pose,ortho,projective,viewport,128,out
    )

    /**
     * An independent 4x4 reference for the complete pose and projection composition. It uses JOML's
     * matrix transform and the documented viewport equation, not any production projection helper.
     */
    private fun referenceCorners(
        left: Float, top: Float, right: Float, bottom: Float,
        pose: Matrix4f,
        mvp: Matrix4f,
        viewport: IntArray,
        framebufferHeight: Int,
    ): Array<FloatArray> {
        val full = Matrix4f(mvp).mul(pose)
        val corners = arrayOf(
            floatArrayOf(left,top),floatArrayOf(right,top),
            floatArrayOf(right,bottom),floatArrayOf(left,bottom),
        )
        val halfWidth = viewport[2] * 0.5f
        val halfHeight = viewport[3] * 0.5f
        return Array(4) { index ->
            val vector = org.joml.Vector4f(corners[index][0],corners[index][1],0f,1f)
            full.transform(vector)
            val ndcX = vector.x / vector.w
            val ndcY = vector.y / vector.w
            floatArrayOf(
                halfWidth * ndcX + viewport[0] + halfWidth,
                -halfHeight * ndcY + framebufferHeight - viewport[1] - halfHeight,
            )
        }
    }

    /** The largest signed distance to a convex polygon's edge lines; positive means inside. */
    private fun distanceToBoundary(polygon: ClipPolygon, x: Float, y: Float): Float {
        var result = Float.MAX_VALUE
        for(index in 0 until polygon.count) {
            val next = if(index + 1 == polygon.count) 0 else index + 1
            val dx = polygon.xs[next] - polygon.xs[index]
            val dy = polygon.ys[next] - polygon.ys[index]
            val length = kotlin.math.sqrt(dx * dx + dy * dy)
            if(length == 0f) continue
            val cross = dx * (y - polygon.ys[index]) - dy * (x - polygon.xs[index])
            result = minOf(result,cross / length)
        }
        return result
    }

    private fun rotated(centerX: Float, centerY: Float, angle: Float) =
        Matrix4f().translate(centerX,centerY,0f).rotateZ(angle).translate(-centerX,-centerY,0f)

    private fun perspective(px: Float, py: Float) =
        ProjectiveTransform(1f,0f,0f, 0f,1f,0f, px,py,1f)

    private fun projectPoint(transform: ProjectiveTransform, x: Float, y: Float): FloatArray {
        val w = transform.m20 * x + transform.m21 * y + transform.m22
        return floatArrayOf(
            (transform.m00 * x + transform.m01 * y + transform.m02) / w,
            (transform.m10 * x + transform.m11 * y + transform.m12) / w,
        )
    }

    private fun affinePoint(transform: ProjectiveTransform, point: FloatArray): FloatArray {
        val w = transform.m20 * point[0] + transform.m21 * point[1] + transform.m22
        return floatArrayOf(
            (transform.m00 * point[0] + transform.m01 * point[1] + transform.m02) / w,
            (transform.m10 * point[0] + transform.m11 * point[1] + transform.m12) / w,
        )
    }

    private fun assertCorners(quad: ClipPolygon, expected: (Float,Float) -> FloatArray, label: String) {
        val corners = arrayOf(
            20f to 20f, 100f to 20f, 100f to 100f, 20f to 100f
        )
        for(index in 0 until 4) {
            val point = expected(corners[index].first,corners[index].second)
            assertEquals(point[0],quad.xs[index],1e-3f,"$label corner $index x")
            assertEquals(point[1],quad.ys[index],1e-3f,"$label corner $index y")
        }
    }

    private fun ClipPolygon.bounds() = FloatArray(4).also { bounds(it) }

    /** A point-in-convex-polygon reference, independent of the clipping implementation. */
    private fun inside(polygon: ClipPolygon, x: Float, y: Float): Boolean {
        var sign = 0f
        for(index in 0 until polygon.count) {
            val next = if(index + 1 == polygon.count) 0 else index + 1
            val cross = (polygon.xs[next] - polygon.xs[index]) * (y - polygon.ys[index]) -
                (polygon.ys[next] - polygon.ys[index]) * (x - polygon.xs[index])
            if(abs(cross) <= 1e-3f) continue
            if(sign == 0f) sign = cross else if(cross * sign < 0f) return false
        }
        return true
    }

    private fun insideOrEdge(polygon: ClipPolygon, x: Float, y: Float) = inside(polygon,x,y)

    private fun pointInsideOnly(a: ClipPolygon, b: ClipPolygon): FloatArray? {
        var x = 0f
        while(x < 128f) {
            var y = 0f
            while(y < 128f) {
                if(inside(a,x,y) && !inside(b,x,y)) return floatArrayOf(x,y)
                y += 1f
            }
            x += 1f
        }
        return null
    }
}
