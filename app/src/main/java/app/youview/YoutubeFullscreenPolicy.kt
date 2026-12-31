package app.youview

/**
 * Real m.youtube.com fullscreen chrome — not the bare [movie_player] DOM FS that
 * [player.toggleFullscreen] produces without exit/gear controls.
 */
object YoutubeFullscreenPolicy {
    fun isRealMobileFullscreen(
        fullscreenElementId: String?,
        exitIconVisible: Boolean,
        domFullscreen: Boolean = true,
    ): Boolean {
        val id = fullscreenElementId?.trim().orEmpty()
        if (id == "player-container-id" || id.contains("player-container")) return true
        // Exit icon alone can false-positive after a failed enter; require DOM FS too.
        if (exitIconVisible && domFullscreen) return true
        return false
    }

    /** movie_player / html5-video-player alone is the API false-positive. */
    fun isBarePlayerApiFullscreen(fullscreenElementId: String?): Boolean {
        val id = fullscreenElementId?.trim().orEmpty()
        return id == "movie_player" || id.contains("html5-video-player")
    }
}
