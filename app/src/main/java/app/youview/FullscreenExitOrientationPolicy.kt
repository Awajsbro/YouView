package app.youview

/**
 * Decides whether exitFullscreen should force USER_PORTRAIT.
 *
 * - Sensor still landscape → keep landscape display; suppress re-entry until portrait.
 * - Display already portrait, or manual FS that started in portrait (holdPortrait) →
 *   force portrait so an upright phone is not left stuck in SENSOR_LANDSCAPE.
 */
object FullscreenExitOrientationPolicy {
    fun shouldForcePortrait(
        displayLandscape: Boolean,
        holdPortraitFullscreen: Boolean,
    ): Boolean = !displayLandscape || holdPortraitFullscreen
}
