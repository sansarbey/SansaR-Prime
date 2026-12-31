package media.conduit.mobile.account

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class IptvChannelEntry(
    val id: String,
    val name: String,
    val url: String,
    val logo: String? = null,
    val group: String? = null,
    val type: String = "tv",
)

@Serializable
data class IptvSourceConfig(
    val id: String,
    val name: String,
    val sourceUrl: String,
    val channels: List<IptvChannelEntry> = emptyList(),
)

private val TvgLogoRegex = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE)
private val GroupTitleRegex = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)

private fun isVodEntry(url: String, group: String?): Boolean {
    val lowerUrl = url.lowercase()
    if (
        lowerUrl.endsWith(".mp4") ||
        lowerUrl.endsWith(".mkv") ||
        lowerUrl.endsWith(".avi") ||
        lowerUrl.endsWith(".mov") ||
        lowerUrl.endsWith(".flv") ||
        lowerUrl.endsWith(".wmv") ||
        "/movie/" in lowerUrl ||
        "/movies/" in lowerUrl ||
        "/series/" in lowerUrl ||
        "/vod/" in lowerUrl
    ) return true
    val grp = group.orEmpty().lowercase()
    return listOf("vod", "movies", "filmler", "series", "diziler")
        .any { keyword -> Regex("""\b$keyword\b""").containsMatchIn(grp) }
}

internal fun parseM3uPlaylist(rawText: String, idPrefix: String = "iptv", liveOnly: Boolean = true): List<IptvChannelEntry> {
    val lines = rawText.lineSequence().map { it.trim().trimStart('\uFEFF') }.filter { it.isNotEmpty() }.toList()
    val channels = mutableListOf<IptvChannelEntry>()
    var pendingName: String? = null
    var pendingLogo: String? = null
    var pendingGroup: String? = null
    var index = 0
    for (line in lines) {
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            pendingLogo = TvgLogoRegex.find(line)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            pendingGroup = GroupTitleRegex.find(line)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            pendingName = line.substringAfterLast(',', "").trim().ifBlank { "Kanal ${index + 1}" }
        } else if (!line.startsWith("#") && (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true))) {
            val name = pendingName ?: "Kanal ${index + 1}"
            if (!liveOnly || !isVodEntry(line, pendingGroup)) {
                index += 1
                channels += IptvChannelEntry(
                    id = "$idPrefix:$index",
                    name = name,
                    url = line,
                    logo = pendingLogo,
                    group = pendingGroup,
                    type = "tv",
                )
            }
            pendingName = null
            pendingLogo = null
            pendingGroup = null
        }
    }
    return channels
}

internal suspend fun fetchIptvPlaylist(
    client: HttpClient,
    rawUrl: String,
    username: String = "",
    password: String = "",
): List<IptvChannelEntry> {
    val trimmed = rawUrl.trim()
    val isXtream = username.isNotBlank() && password.isNotBlank()
    if (isXtream) {
        val base = trimmed.trimEnd('/')
        val apiUrl = "$base/player_api.php?username=${username.trim()}&password=${password.trim()}&action=get_live_streams"
        val response = client.get(apiUrl)
        if (!response.status.isSuccess()) {
            throw ServerRequestException("Xtream sunucusu yanıt vermedi (${response.status.value})", response.status.value)
        }
        val array = runCatching { Json.parseToJsonElement(response.bodyAsText()).jsonArray }.getOrNull()
            ?: throw ServerRequestException("Xtream kanal listesi okunamadı", 400)
        return array.mapNotNull { el ->
            val obj = el.jsonObject
            val streamId = obj["stream_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "Kanal $streamId"
            val icon = obj["stream_icon"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            IptvChannelEntry(
                id = "xtream:$streamId",
                name = name,
                url = "$base/live/${username.trim()}/${password.trim()}/$streamId.m3u8",
                logo = icon,
                group = "Xtream Canlı TV",
                type = "tv",
            )
        }
    }
    val response = client.get(trimmed)
    if (!response.status.isSuccess()) {
        throw ServerRequestException("M3U listesi indirilemedi (${response.status.value})", response.status.value)
    }
    val body = response.bodyAsText()
    val channels = parseM3uPlaylist(body)
    if (channels.isNotEmpty()) return channels
    if (body.contains("#EXT-X-STREAM-INF", ignoreCase = true) || trimmed.contains(".m3u8", ignoreCase = true)) {
        return listOf(
            IptvChannelEntry(
                id = "iptv:1",
                name = "Canlı Yayın",
                url = trimmed,
                logo = null,
                group = "Canlı TV",
                type = "tv",
            ),
        )
    }
    throw ServerRequestException("M3U içinde oynatılabilir canlı TV kanalı bulunamadı", 400)
}

internal fun detectTurkishStreamBadge(text: String): String? {
    val lower = text.lowercase()
    return when {
        "dublaj" in lower || "tr dub" in lower || "türkçe dub" in lower -> "Türkçe Dublaj"
        "altyazı" in lower || "altyazi" in lower || "tr sub" in lower || "türkçe" in lower || "turkce" in lower -> "Türkçe Altyazı"
        else -> null
    }
}
