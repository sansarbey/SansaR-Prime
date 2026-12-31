package media.conduit.mobile.account

import kotlinx.serialization.Serializable

@Serializable
data class NuvioScraperEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val supportedTypes: List<String> = emptyList(),
    val filename: String = "",
    val scriptUrl: String = "",
    val enabled: Boolean = true,
)

@Serializable
data class NuvioRepositoryConfig(
    val id: String,
    val name: String,
    val manifestUrl: String,
    val scrapers: List<NuvioScraperEntry> = emptyList(),
)

internal expect suspend fun executeNuvioScraper(
    scriptCode: String,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
): List<StreamItem>
