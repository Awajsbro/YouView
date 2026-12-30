package app.youview

data class QueueItem(
    val videoId: String,
    val title: String,
    val url: String,
    /** True only when the user explicitly chose « Ajouter à la file ». */
    val queued: Boolean = false,
)
