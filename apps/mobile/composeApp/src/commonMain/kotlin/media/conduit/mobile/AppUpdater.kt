package media.conduit.mobile

data class AppUpdateInfo(
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
)

internal expect fun currentAppVersionName(): String

internal expect suspend fun checkGithubUpdate(): AppUpdateInfo?

internal expect suspend fun downloadAndInstallApk(
    apkUrl: String,
    onProgress: (Float) -> Unit,
): Result<Unit>
