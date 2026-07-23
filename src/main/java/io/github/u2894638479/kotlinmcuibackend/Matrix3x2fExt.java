package io.github.u2894638479.kotlinmcuibackend;

/**
 * Public interface for the extended 3×3 {@link org.joml.Matrix3x2f}.
 * Kotlin code casts {@code renderParam.pose()} to this interface to
 * access third-row methods injected by the Mixin.
 */
public interface Matrix3x2fExt {
    void kotlinmcui$setRow3(float r0, float r1, float r2);
    float kotlinmcui$m02();
    float kotlinmcui$m12();
    float kotlinmcui$m22();
    void kotlinmcui$mul3x3(org.joml.Matrix3x2f other);
}
