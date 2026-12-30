package com.example.voicedialauto.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Material 3 Expressive motion tokens.
 *
 * `MaterialExpressiveTheme` / `MotionScheme` are internal in material3 1.4 stable and only
 * became public in material3 1.5, which requires compileSdk 37 + AGP 9.1. This project stays
 * on compileSdk 36 / AGP 8.13 for Android Auto compatibility, so the expressive motion
 * scheme is expressed here with the same spring parameters and used by every animated
 * component (settings transitions, expanding account rows, rotating chevrons).
 * When the toolchain moves to SDK 37, replace this with `MotionScheme.expressive()`.
 */
object ExpressiveMotion {

    /** Default spatial: movement of components (expand/collapse, slide, rotate). */
    fun <T> spatialSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.8f,
        stiffness = 380f,
        visibilityThreshold = null,
    )

    /** Fast spatial: small, quick movements. */
    fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.6f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = null,
    )

    /** Default effects: fades and color changes (no overshoot). */
    fun <T> effectsSpec(): FiniteAnimationSpec<T> = tween(durationMillis = 200)

    /** Fast effects. */
    fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = tween(durationMillis = 100)
}
