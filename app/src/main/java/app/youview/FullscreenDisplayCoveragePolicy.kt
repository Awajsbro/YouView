package app.youview

/**
 * Native gate for immersive YouTube fullscreen: CSS/video "fit" can pass while
 * GeckoView itself is laid out shorter than the display (root still padded for
 * system bars, or immersive applied after the first layout). Confirm FS only
 * when the on-screen GeckoView rect covers the display within [slackPx].
 */
object FullscreenDisplayCoveragePolicy {
    const val DEFAULT_SLACK_PX = 8

    fun coversDisplay(
        viewLeftOnScreen: Int,
        viewTopOnScreen: Int,
        viewWidth: Int,
        viewHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        slackPx: Int = DEFAULT_SLACK_PX,
    ): Boolean = detail(
        viewLeftOnScreen,
        viewTopOnScreen,
        viewWidth,
        viewHeight,
        displayWidth,
        displayHeight,
        slackPx,
    ) == "cover"

    fun detail(
        viewLeftOnScreen: Int,
        viewTopOnScreen: Int,
        viewWidth: Int,
        viewHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        slackPx: Int = DEFAULT_SLACK_PX,
    ): String {
        if (displayWidth < 2 || displayHeight < 2) return "cover"
        if (viewWidth < 2 || viewHeight < 2) return "view-zero"
        if (viewLeftOnScreen > slackPx) return "inset-left"
        if (viewTopOnScreen > slackPx) return "inset-top"
        val rightGap = displayWidth - (viewLeftOnScreen + viewWidth)
        val bottomGap = displayHeight - (viewTopOnScreen + viewHeight)
        if (rightGap > slackPx) return "short-width"
        if (bottomGap > slackPx) return "short-height"
        return "cover"
    }
}
