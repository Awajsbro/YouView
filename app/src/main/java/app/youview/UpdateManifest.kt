package app.youview

import org.json.JSONObject

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
) {
    companion object {
        fun parse(raw: String): UpdateManifest {
            val json = JSONObject(raw)
            val versionCode = json.getInt("versionCode")
            val apkUrl = json.getString("apkUrl")
            val sha256 = json.getString("sha256").lowercase()
            require(versionCode > 0) { "versionCode must be positive" }
            require(apkUrl.startsWith("https://")) { "apkUrl must be https" }
            require(sha256.matches(Regex("^[0-9a-f]{64}$"))) { "sha256 must be 64 hex chars" }
            return UpdateManifest(
                versionCode = versionCode,
                versionName = json.optString("versionName"),
                apkUrl = apkUrl,
                sha256 = sha256,
            )
        }
    }
}
