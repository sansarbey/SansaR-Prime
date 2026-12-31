package media.conduit.mobile.account

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess

data class CommunityAddonEntry(
    val slug: String,
    val name: String,
    val pageUrl: String,
)

data class CommunityAddonsPage(
    val items: List<CommunityAddonEntry>,
    val page: Int,
    val totalPages: Int,
)

private val AddonSlugRegex = Regex("""/addons/([a-z0-9-]+)""")
private val ManifestUrlRegex = Regex("""(?:https?|stremio)://[^"'\s<>\\]+?manifest\.json""")
private val PageParamRegex = Regex("""page=(\d+)""")
private val TotalPagesRegex = Regex(""""totalPages"\s*:\s*(\d+)""")
private val PageOfRegex = Regex("""Page\s+\d+\s+of\s+(\d+)""", RegexOption.IGNORE_CASE)

internal suspend fun fetchStremioAddonsNetPage(
    client: HttpClient,
    page: Int = 1,
    query: String = "",
): CommunityAddonsPage {
    val response = client.get("https://stremio-addons.net/addons") {
        if (page > 1) parameter("page", page)
        if (query.isNotBlank()) parameter("query", query.trim())
    }
    if (!response.status.isSuccess()) {
        throw ServerRequestException("stremio-addons.net yüklenemedi (HTTP ${response.status.value})", response.status.value)
    }
    val html = response.bodyAsText()
    val slugs = AddonSlugRegex.findAll(html)
        .map { it.groupValues[1] }
        .filter { it.isNotBlank() && it != "new" && it != "submit" }
        .distinct()
        .toList()
    val items = slugs.map { slug ->
        val pretty = slug.split('-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { c -> c.uppercase() } }
        CommunityAddonEntry(
            slug = slug,
            name = pretty,
            pageUrl = "https://stremio-addons.net/addons/$slug",
        )
    }
    val parsedTotal = TotalPagesRegex.find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: PageOfRegex.find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: PageParamRegex.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()
        ?: page
    val totalPages = maxOf(page, parsedTotal)
    return CommunityAddonsPage(items = items, page = page, totalPages = totalPages)
}

internal suspend fun resolveStremioAddonsNetManifest(
    client: HttpClient,
    slug: String,
): String {
    val response = client.get("https://stremio-addons.net/addons/$slug")
    if (!response.status.isSuccess()) {
        throw ServerRequestException("Eklenti sayfası açılamadı (HTTP ${response.status.value})", response.status.value)
    }
    val html = response.bodyAsText()
    val found = ManifestUrlRegex.find(html)?.value
        ?: throw ServerRequestException("Bu eklenti için manifest.json adresi bulunamadı", 404)
    return if (found.startsWith("stremio://")) {
        "https://" + found.removePrefix("stremio://")
    } else {
        found
    }
}
