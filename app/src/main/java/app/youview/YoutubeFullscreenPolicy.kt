package app.youview

/**
 * Real m.youtube.com fullscreen chrome — not the bare [movie_player] DOM FS that
 * [player.toggleFullscreen] produces without exit/gear controls.
 */
object YoutubeFullscreenPolicy {
    fun isRealMobileFullscreen(
        fullscreenElementId: String?,
        exitIconVisible: Boolean,
    ): Boolean {
        if (exitIconVisible) return true
        val id = fullscreenElementId?.trim().orEmpty()
        if (id == "player-container-id") return true
        if (id.contains("player-container")) return true
        return false
    }

    /** movie_player / html5-video-player alone is the API false-positive. */
    fun isBarePlayerApiFullscreen(fullscreenElementId: String?): Boolean {
        val id = fullscreenElementId?.trim().orEmpty()
        return id == "movie_player" || id.contains("html5-video-player")
    }
}
