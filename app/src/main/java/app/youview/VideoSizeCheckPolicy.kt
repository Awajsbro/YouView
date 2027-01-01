package app.youview

/**
 * Helper self-check: the video rect must be non-zero, lie inside both the player
 * and the viewport, and not be much smaller than the player (PiP leftover).
 * In PiP, compare against the GeckoView/window viewport after MATCH_PARENT resize —
 * not a leftover landscape FS page rect (e.g. left:92 in a 920-wide layout).
 */
object VideoSizeCheckPolicy {
    const val TOLERANCE_PX = 8
    const val MIN_FILL_RATIO = 0.85
    const val PIP_MIN_AXIS_FILL = 0.92
    const val PIP_MAX_ORIGIN = 16.0

    fun isAcceptable(
        videoLeft: Double,
        videoTop: Double,
        videoWidth: Double,
        videoHeight: Double,
        playerLeft: Double,
        playerTop: Double,
        playerWidth: Double,
        playerHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
        uiMode: String = "expanded",
    ): Boolean = detail(
        videoLeft, videoTop, videoWidth, videoHeight,
        playerLeft, playerTop, playerWidth, playerHeight,
        viewportWidth, viewportHeight, uiMode,
    ) == "fit"

    fun detail(
        videoLeft: Double,
        videoTop: Double,
        videoWidth: Double,
        videoHeight: Double,
        playerLeft: Double,
        playerTop: Double,
        playerWidth: Double,
        playerHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
        uiMode: String = "expanded",
    ): String {
        if (videoWidth < 2.0 || videoHeight < 2.0) return "video-zero"
        if (playerWidth < 2.0 || playerHeight < 2.0) return "missing-el"
        val vBottom = videoTop + videoHeight
        val vRight = videoLeft + videoWidth
        val pBottom = playerTop + playerHeight
        val pRight = playerLeft + playerWidth
        if (videoTop < playerTop - TOLERANCE_PX ||
            videoLeft < playerLeft - TOLERANCE_PX ||
            vBottom > pBottom + TOLERANCE_PX ||
            vRight > pRight + TOLERANCE_PX
        ) {
            return "outside-player"
        }
        if (videoTop < -TOLERANCE_PX.toDouble() ||
            videoLeft < -TOLERANCE_PX.toDouble() ||
            vBottom > viewportHeight + TOLERANCE_PX ||
            vRight > viewportWidth + TOLERANCE_PX
        ) {
            return "outside-viewport"
        }
        if (uiMode == "pip") {
            // Fixed inset video must own the PiP window; leftover FS offset fails.
            if (videoLeft > PIP_MAX_ORIGIN || videoTop > PIP_MAX_ORIGIN) {
                return "pip-offset"
            }
            if (viewportWidth >= 40.0 && viewportHeight >= 40.0) {
                val fillW = videoWidth / viewportWidth
                val fillH = videoHeight / viewportHeight
                if (fillW < PIP_MIN_AXIS_FILL && fillH < PIP_MIN_AXIS_FILL) {
                    return "undersized"
                }
                if (maxOf(fillW, fillH) < PIP_MIN_AXIS_FILL) {
                    return "undersized"
                }
            }
            return "fit"
        }
        // Letterboxing/pillarboxing fills one axis; reject only when neither does
        // (much smaller leftover after PiP / bad layout).
        if (playerWidth >= 80.0 &&
            videoWidth < playerWidth * MIN_FILL_RATIO &&
            videoHeight < playerHeight * MIN_FILL_RATIO
        ) {
            return "undersized"
        }
        // Shifted player shell (typical post-PiP leftover), not letterboxing inside a
        // full-width player.
        if (viewportWidth >= 80.0 &&
            uiMode != "mini" &&
            playerLeft > 24.0 &&
            playerWidth < viewportWidth * 0.92
        ) {
            return "undersized-viewport"
        }
        return "fit"
    }

    /**
     * Native GeckoView size is the PiP source of truth. CSS innerWidth /
     * visualViewport can report a filled PiP rect while the compositor still
     * paints the leftover landscape-FS viewport (left half black, video cropped).
     *
     * [geckoWidthPx] / [geckoHeightPx] are view pixels. CSS lengths are compared
     * after converting with [devicePixelRatio], or treated as already-CSS when
     * that is closer to [innerWidth].
     */
    fun cssViewportMatchesGecko(
        innerWidth: Double,
        innerHeight: Double,
        geckoWidthPx: Int,
        geckoHeightPx: Int,
        devicePixelRatio: Double,
        visualViewportW: Double = 0.0,
        visualViewportH: Double = 0.0,
    ): Boolean {
        if (geckoWidthPx < 2 || geckoHeightPx < 2) return true
        if (innerWidth < 2.0 || innerHeight < 2.0) return false
        val geckoCssW = geckoSizeInCssPx(geckoWidthPx, devicePixelRatio, innerWidth)
        val geckoCssH = geckoSizeInCssPx(geckoHeightPx, devicePixelRatio, innerHeight)
        if (!axisClose(innerWidth, geckoCssW) || !axisClose(innerHeight, geckoCssH)) {
            return false
        }
        if (visualViewportW >= 2.0 && !axisClose(visualViewportW, geckoCssW)) return false
        if (visualViewportH >= 2.0 && !axisClose(visualViewportH, geckoCssH)) return false
        return true
    }

    fun geckoSizeInCssPx(geckoPx: Int, devicePixelRatio: Double, innerCss: Double): Double {
        val dpr = if (devicePixelRatio > 0.5) devicePixelRatio else 1.0
        val asCss = geckoPx / dpr
        if (innerCss <= 0.0) return asCss
        val distPx = kotlin.math.abs(innerCss - geckoPx.toDouble())
        val distCss = kotlin.math.abs(innerCss - asCss)
        // Prefer the interpretation closer to the CSS viewport we actually got.
        return if (distPx + 0.5 < distCss) geckoPx.toDouble() else asCss
    }

    private fun axisClose(css: Double, geckoCss: Double): Boolean {
        if (geckoCss < 2.0) return true
        val tol = maxOf(16.0, geckoCss * 0.20)
        return kotlin.math.abs(css - geckoCss) <= tol
    }

    /**
     * [GeckoSession.getSurfaceBounds] reflects the last size passed to
     * [org.mozilla.geckoview.GeckoDisplay.surfaceChanged]. When TextureView
     * resizes into PiP without that callback, bounds stay at the landscape-FS
     * size while the View is already PiP-sized.
     */
    fun surfaceBoundsMatchView(
        surfaceWidth: Int,
        surfaceHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (viewWidth < 2 || viewHeight < 2) return true
        if (surfaceWidth < 2 || surfaceHeight < 2) return true
        val tolW = maxOf(8, (viewWidth * 0.08).toInt())
        val tolH = maxOf(8, (viewHeight * 0.08).toInt())
        return kotlin.math.abs(surfaceWidth - viewWidth) <= tolW &&
            kotlin.math.abs(surfaceHeight - viewHeight) <= tolH
    }

    /**
     * Immersive FS confirm: CSS must match the GeckoView within a few CSS px.
     * The loose PiP [cssViewportMatchesGecko] 20% tolerance still accepts a
     * ~nav-bar-tall shortfall that leaves a black band under YT chrome.
     */
    fun cssViewportMatchesGeckoStrict(
        innerWidth: Double,
        innerHeight: Double,
        geckoWidthPx: Int,
        geckoHeightPx: Int,
        devicePixelRatio: Double,
        visualViewportW: Double = 0.0,
        visualViewportH: Double = 0.0,
        slackCssPx: Double = 12.0,
    ): Boolean {
        if (geckoWidthPx < 2 || geckoHeightPx < 2) return true
        if (innerWidth < 2.0 || innerHeight < 2.0) return false
        val geckoCssW = geckoSizeInCssPx(geckoWidthPx, devicePixelRatio, innerWidth)
        val geckoCssH = geckoSizeInCssPx(geckoHeightPx, devicePixelRatio, innerHeight)
        if (kotlin.math.abs(innerWidth - geckoCssW) > slackCssPx) return false
        if (kotlin.math.abs(innerHeight - geckoCssH) > slackCssPx) return false
        if (visualViewportW >= 2.0 &&
            kotlin.math.abs(visualViewportW - geckoCssW) > slackCssPx
        ) {
            return false
        }
        if (visualViewportH >= 2.0 &&
            kotlin.math.abs(visualViewportH - geckoCssH) > slackCssPx
        ) {
            return false
        }
        return true
    }

    /**
     * True when the video or player shell bottom reaches the CSS viewport
     * bottom (black band under real YT FS = short content inside a full view).
     */
    fun contentReachesViewportBottom(
        videoTop: Double,
        videoHeight: Double,
        playerTop: Double,
        playerHeight: Double,
        innerHeight: Double,
        slackPx: Double = 12.0,
    ): Boolean {
        if (innerHeight < 80.0) return true
        val videoBottom = if (videoHeight >= 2.0) videoTop + videoHeight else 0.0
        val playerBottom = if (playerHeight >= 2.0) playerTop + playerHeight else 0.0
        val contentBottom = maxOf(videoBottom, playerBottom)
        if (contentBottom < 2.0) return false
        return contentBottom >= innerHeight - slackPx
    }
}
