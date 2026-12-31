package media.conduit.mobile

import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import media.conduit.mobile.foundation.AndroidContextHolder
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val GITHUB_LATEST_RELEASE_URL =
    "https://api.github.com/repos/sansarbey/SansaR-Prime/releases/latest"

private val updaterClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private val updaterJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal actual fun currentAppVersionName(): String = runCatching {
    val ctx = AndroidContextHolder.applicationContext
    @Suppress("DEPRECATION")
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
}.getOrDefault("1.0.0")

private fun isRemoteVersionNewer(remote: String, local: String): Boolean {
    val rParts = remote.removePrefix("v").removePrefix("V")
        .substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
    val lParts = local.removePrefix("v").removePrefix("V")
        .substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
    val maxLen = maxOf(rParts.size, lParts.size)
    for (i in 0 until maxLen) {
        val r = rParts.getOrElse(i) { 0 }
        val l = lParts.getOrElse(i) { 0 }
        if (r > l) return true
        if (r < l) return false
    }
    return false
}

internal actual suspend fun checkGithubUpdate(): AppUpdateInfo? = withContext(Dispatchers.IO) {
    runCatching {
        val request = Request.Builder()
            .url(GITHUB_LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SansaR-Prime-Android")
            .build()
        updaterClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val body = resp.body?.string().orEmpty()
            val obj = updaterJson.parseToJsonElement(body).jsonObject
            val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (tag.isBlank()) return@withContext null
            val localVersion = currentAppVersionName()
            if (!isRemoteVersionNewer(tag, localVersion)) return@withContext null
            val notes = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val apkAsset = obj["assets"]?.jsonArray.orEmpty()
                .mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                .firstOrNull { asset ->
                    asset["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
                }
            val apkUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                ?: return@withContext null
            AppUpdateInfo(
                versionName = tag,
                releaseNotes = notes,
                apkUrl = apkUrl,
            )
        }
    }.getOrNull()
}

internal actual suspend fun downloadAndInstallApk(
    apkUrl: String,
    onProgress: (Float) -> Unit,
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val ctx = AndroidContextHolder.applicationContext
        val updatesDir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "SansaR-Prime-update.apk")
        val request = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "SansaR-Prime-Android")
            .build()
        updaterClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Güncelleme indirilemedi (HTTP ${resp.code})")
            }
            val body = resp.body ?: error("Boş indirme yanıtı")
            val total = body.contentLength()
            var downloaded = 0L
            body.byteStream().use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
        }
        onProgress(1f)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }
}
