package io.github.u2894638479.kotlinmcuibackend.mixin;

import io.github.u2894638479.kotlinmcuibackend.Matrix3x2fExt;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import org.joml.Vector2f;
import org.joml.Vector2fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Extends {@link Matrix3x2f} (column-major: m00,m01 | m10,m11 | m20,m21)
 * with a third row to support perspective projection.
 *
 * <p>New fields {@code kotlinmcui_m02}, {@code kotlinmcui_m12},
 * {@code kotlinmcui_m22} represent the third-row Z-components.
 * With m02=m12=0 and m22=1, behaviour is identical to the original.
 */
@Mixin(Matrix3x2f.class)
public abstract class Matrix3x2fMixin implements Matrix3x2fExt {

    @Shadow public float m00, m01;
    @Shadow public float m10, m11;
    @Shadow public float m20, m21;

    @Unique private float kotlinmcui_m02, kotlinmcui_m12, kotlinmcui_m22 = 1f;

    @Override
    @Unique
    public void kotlinmcui$setRow3(float r0, float r1, float r2) {
        this.kotlinmcui_m02 = r0;
        this.kotlinmcui_m12 = r1;
        this.kotlinmcui_m22 = r2;
    }

    @Override @Unique public float kotlinmcui$m02() { return kotlinmcui_m02; }
    @Override @Unique public float kotlinmcui$m12() { return kotlinmcui_m12; }
    @Override @Unique public float kotlinmcui$m22() { return kotlinmcui_m22; }

    @Override
    @Unique
    public void kotlinmcui$mul3x3(Matrix3x2f other) {
        float na00 = m00, na01 = m01, na02 = kotlinmcui_m02;
        float na10 = m10, na11 = m11, na12 = kotlinmcui_m12;
        float na20 = m20, na21 = m21, na22 = kotlinmcui_m22;

        Matrix3x2fMixin om = (Matrix3x2fMixin) (Object) other;
        float ob00 = om.m00, ob01 = om.m01, ob02 = om.kotlinmcui_m02;
        float ob10 = om.m10, ob11 = om.m11, ob12 = om.kotlinmcui_m12;
        float ob20 = om.m20, ob21 = om.m21, ob22 = om.kotlinmcui_m22;

        // C = A * B  (column-major 3×3)
        this.m00 = na00 * ob00 + na10 * ob01 + na20 * ob02;
        this.m01 = na01 * ob00 + na11 * ob01 + na21 * ob02;
        this.kotlinmcui_m02 = na02 * ob00 + na12 * ob01 + na22 * ob02;

        this.m10 = na00 * ob10 + na10 * ob11 + na20 * ob12;
        this.m11 = na01 * ob10 + na11 * ob11 + na21 * ob12;
        this.kotlinmcui_m12 = na02 * ob10 + na12 * ob11 + na22 * ob12;

        this.m20 = na00 * ob20 + na10 * ob21 + na20 * ob22;
        this.m21 = na01 * ob20 + na11 * ob21 + na21 * ob22;
        this.kotlinmcui_m22 = na02 * ob20 + na12 * ob21 + na22 * ob22;
    }

    // ── transformPosition overloads ──────────────────────────────────────

    /** Apply perspective division to (x, y) if third row is non-identity. */
    @Unique
    private void kotlinmcui$applyProjection(Vector2f v) {
        float x = v.x, y = v.y;
        float w = kotlinmcui_m02 * x + kotlinmcui_m12 * y + kotlinmcui_m22;
        v.x = (m00 * x + m10 * y + m20) / w;
        v.y = (m01 * x + m11 * y + m21) / w;
    }

    @Inject(method = "transformPosition(Lorg/joml/Vector2f;)Lorg/joml/Vector2f;",
            at = @At("HEAD"), cancellable = true)
    private void kotlinmcui$onTransformPosition(Vector2f v, CallbackInfoReturnable<Vector2f> cir) {
        if (kotlinmcui_m02 == 0f && kotlinmcui_m12 == 0f && kotlinmcui_m22 == 1f) return;
        kotlinmcui$applyProjection(v);
        cir.setReturnValue(v);
    }

    @Inject(method = "transformPosition(Lorg/joml/Vector2fc;Lorg/joml/Vector2f;)Lorg/joml/Vector2f;",
            at = @At("HEAD"), cancellable = true)
    private void kotlinmcui$onTransformPosition(Vector2fc v, Vector2f dest, CallbackInfoReturnable<Vector2f> cir) {
        if (kotlinmcui_m02 == 0f && kotlinmcui_m12 == 0f && kotlinmcui_m22 == 1f) return;
        dest.set(v);
        kotlinmcui$applyProjection(dest);
        cir.setReturnValue(dest);
    }

    @Inject(method = "transformPosition(FFLorg/joml/Vector2f;)Lorg/joml/Vector2f;",
            at = @At("HEAD"), cancellable = true)
    private void kotlinmcui$onTransformPosition(float x, float y, Vector2f dest, CallbackInfoReturnable<Vector2f> cir) {
        if (kotlinmcui_m02 == 0f && kotlinmcui_m12 == 0f && kotlinmcui_m22 == 1f) return;
        dest.set(x, y);
        kotlinmcui$applyProjection(dest);
        cir.setReturnValue(dest);
    }

    @Inject(method = "<init>(Lorg/joml/Matrix3x2fc;)V",
            at = @At("TAIL"))
    private void kotlinmcui$init(Matrix3x2fc mat, CallbackInfo ci) {
        Matrix3x2fExt matrixExt = (Matrix3x2fExt) mat;
        kotlinmcui_m02 = matrixExt.kotlinmcui$m02();
        kotlinmcui_m12 = matrixExt.kotlinmcui$m12();
        kotlinmcui_m22 = matrixExt.kotlinmcui$m22();
    }

    @Inject(method = "set(Lorg/joml/Matrix3x2fc;)Lorg/joml/Matrix3x2f;",
            at = @At("RETURN"))
    private void kotlinmcui$set(Matrix3x2fc m, CallbackInfoReturnable<Matrix3x2f> cir) {
        Matrix3x2fExt matrixExt = (Matrix3x2fExt) m;
        kotlinmcui_m02 = matrixExt.kotlinmcui$m02();
        kotlinmcui_m12 = matrixExt.kotlinmcui$m12();
        kotlinmcui_m22 = matrixExt.kotlinmcui$m22();
    }
}
