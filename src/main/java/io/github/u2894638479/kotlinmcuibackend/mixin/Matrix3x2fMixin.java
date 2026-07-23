package io.github.u2894638479.kotlinmcuibackend.mixin;

import org.joml.Matrix3x2f;
import org.joml.Vector2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Extends {@link Matrix3x2f} with a third row (m20, m21, m22), making it
 * a de facto 3×3 matrix with perspective projection support.
 *
 * <p>The third row defaults to (0, 0, 1) — identity behaviour. Set via
 * {@link Matrix3x2fExt#kotlinmcui$setRow3}. The extension is accessed
 * by casting to {@link Matrix3x2fExt}:
 * <pre>{@code
 *   (Matrix3x2fExt) (Object) pose;
 *   ext.kotlinmcui$setRow3(m20, m21, m22);
 * }</pre>
 */
@Mixin(Matrix3x2f.class)
public abstract class Matrix3x2fMixin implements Matrix3x2fExt {

    @Shadow public float m00;
    @Shadow public float m01;
    @Shadow public float m02;
    @Shadow public float m10;
    @Shadow public float m11;
    @Shadow public float m12;

    @Unique
    private float m20, m21, m22 = 1f;

    @Override
    @Unique
    public void kotlinmcui$setRow3(float r0, float r1, float r2) {
        this.m20 = r0;
        this.m21 = r1;
        this.m22 = r2;
    }

    @Override
    @Unique
    public float kotlinmcui$m20() { return m20; }

    @Override
    @Unique
    public float kotlinmcui$m21() { return m21; }

    @Override
    @Unique
    public float kotlinmcui$m22() { return m22; }

    @Override
    @Unique
    public void kotlinmcui$mul3x3(Matrix3x2f other) {
        float nm00 = this.m00, nm01 = this.m01, nm02 = this.m02;
        float nm10 = this.m10, nm11 = this.m11, nm12 = this.m12;
        float nm20 = this.m20, nm21 = this.m21, nm22 = this.m22;

        Matrix3x2fMixin om = (Matrix3x2fMixin) (Object) other;
        float om00 = om.m00, om01 = om.m01, om02 = om.m02;
        float om10 = om.m10, om11 = om.m11, om12 = om.m12;
        float om20 = om.m20, om21 = om.m21, om22 = om.m22;

        this.m00 = nm00 * om00 + nm01 * om10 + nm02 * om20;
        this.m01 = nm00 * om01 + nm01 * om11 + nm02 * om21;
        this.m02 = nm00 * om02 + nm01 * om12 + nm02 * om22;

        this.m10 = nm10 * om00 + nm11 * om10 + nm12 * om20;
        this.m11 = nm10 * om01 + nm11 * om11 + nm12 * om21;
        this.m12 = nm10 * om02 + nm11 * om12 + nm12 * om22;

        this.m20 = nm20 * om00 + nm21 * om10 + nm22 * om20;
        this.m21 = nm20 * om01 + nm21 * om11 + nm22 * om21;
        this.m22 = nm20 * om02 + nm21 * om12 + nm22 * om22;
    }

    /**
     * Intercept {@code transformPosition} to apply perspective division.
     * The standard 2D transform is (m00*x+m01*y+m02, m10*x+m11*y+m12).
     * With the third row, we divide by w = m20*x+m21*y+m22.
     */
    @Inject(method = "transformPosition(Lorg/joml/Vector2f;)Lorg/joml/Vector2f;", at = @At("HEAD"), cancellable = true)
    private void onTransformPosition(Vector2f v, CallbackInfoReturnable<Vector2f> cir) {
        if (m20 == 0f && m21 == 0f && m22 == 1f) return; // no projection — use default
        float x = v.x, y = v.y;
        float w = m20 * x + m21 * y + m22;
        if (w == 0f) return;
        v.x = (m00 * x + m01 * y + m02) / w;
        v.y = (m10 * x + m11 * y + m12) / w;
        cir.setReturnValue(v);
    }
}
