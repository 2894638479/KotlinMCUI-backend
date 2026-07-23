package io.github.u2894638479.kotlinmcuibackend.mixin;

import org.joml.Matrix3x2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Extends {@link Matrix3x2f} with a third row (m20, m21, m22), making it
 * a de facto 3×3 matrix. This enables full projection transforms for GUI
 * rendering without changing the framework's renderer interface.
 */
@Mixin(Matrix3x2f.class)
public abstract class Matrix3x2fMixin {

    @Unique
    private float m20, m21 = 0f, m22 = 1f;

    @Unique
    public void kotlinmcui$setRow3(float r0, float r1, float r2) {
        this.m20 = r0;
        this.m21 = r1;
        this.m22 = r2;
    }

    @Unique
    public float kotlinmcui$m20() { return m20; }

    @Unique
    public float kotlinmcui$m21() { return m21; }

    @Unique
    public float kotlinmcui$m22() { return m22; }

    /**
     * Full 3×3 matrix multiplication: {@code this = this * other}.
     * Called from the backend after the standard {@link #mul(Matrix3x2f)}
     * to also compose the third row and column.
     */
    @Unique
    public void kotlinmcui$mul3x3(Matrix3x2f other) {
        float nm00 = this.m00, nm01 = this.m01, nm02 = this.m02;
        float nm10 = this.m10, nm11 = this.m11, nm12 = this.m12;
        float nm20 = this.m20, nm21 = this.m21, nm22 = this.m22;

        float om00 = other.m00, om01 = other.m01, om02 = other.m02;
        float om10 = other.m10, om11 = other.m11, om12 = other.m12;
        float om20 = (other instanceof Matrix3x2fMixin m) ? m.m20 : 0f;
        float om21 = (other instanceof Matrix3x2fMixin m) ? m.m21 : 0f;
        float om22 = (other instanceof Matrix3x2fMixin m) ? m.m22 : 1f;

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
}
