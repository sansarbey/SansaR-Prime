package media.conduit.mobile.account

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.random.Random
import kotlin.time.Clock
import media.conduit.mobile.foundation.LocalStandaloneEndpoint
import media.conduit.mobile.foundation.SecureStore
import media.conduit.mobile.normalizeManifestUrl

private const val LOCAL_STATE_KEY = "local_standalone_state_v1"
private const val LOCAL_HOUSEHOLD_ID = "local-household"
private const val LOCAL_DEFAULT_PROFILE_ID = "local-default"

internal val LocalStandaloneSession = StoredSession(
    serverBaseUrl = LocalStandaloneEndpoint.baseUrl,
    token = "local-standalone-token",
    expiresAt = "2099-12-31T23:59:59Z",
)

@Serializable
private data class LocalProfileData(
    val id: String,
    val name: String,
    val isKids: Boolean = false,
    val avatarColor: String? = "#E5A00D",
    val avatarUrl: String? = null,
    val homeRows: List<HomeRowSetting> = emptyList(),
    val collections: List<MediaCollection> = emptyList(),
    val addonSourceProfileId: String? = null,
    val pin: String? = null,
    val addons: List<InstalledAddonSummary> = emptyList(),
    val library: List<LibraryItemSummary> = emptyList(),
    val progress: List<ProgressSummary> = emptyList(),
    val queue: List<PlaybackQueueItem> = emptyList(),
)

@Serializable
private data class LocalStandaloneState(
    val parentalPin: String? = null,
    val revision: Long = 1L,
    val profiles: List<LocalProfileData> = emptyList(),
    val iptvSources: List<IptvSourceConfig> = emptyList(),
    val nuvioRepos: List<NuvioRepositoryConfig> = emptyList(),
)

internal class LocalStandaloneBackend(
    private val store: SecureStore,
    private val client: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val nuvioScriptCache = mutableMapOf<String, String>()

    private fun nowIso(): String = Clock.System.now().toString()

    private fun newId(prefix: String): String =
        "$prefix-${Random.nextLong(100_000L, 999_999L)}-${Clock.System.now().toEpochMilliseconds()}"

    private fun defaultCinemetaManifest(): JsonObject = json.parseToJsonElement(
        """
        {
          "id": "com.linvo.cinemeta",
          "version": "3.0.14",
          "name": "Cinemeta",
          "description": "Film ve dizi katalogları için resmi eklenti",
          "resources": ["catalog", "meta"],
          "types": ["movie", "series"],
          "idPrefixes": ["tt"],
          "catalogs": [
            {"type": "movie", "id": "top", "name": "Popüler Filmler", "extra": [{"name": "search", "isRequired": false}, {"name": "genre", "isRequired": false, "options": ["Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"]}, {"name": "skip", "isRequired": false}]},
            {"type": "series", "id": "top", "name": "Popüler Diziler", "extra": [{"name": "search", "isRequired": false}, {"name": "genre", "isRequired": false, "options": ["Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"]}, {"name": "skip", "isRequired": false}]},
            {"type": "movie", "id": "year", "name": "Yeni Filmler", "extra": [{"name": "genre", "isRequired": false, "options": ["Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"]}, {"name": "skip", "isRequired": false}]},
            {"type": "series", "id": "year", "name": "Yeni Diziler", "extra": [{"name": "genre", "isRequired": false, "options": ["Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"]}, {"name": "skip", "isRequired": false}]}
          ]
        }
        """.trimIndent(),
    ).jsonObject

    private fun defaultOpenSubtitlesManifest(): JsonObject = json.parseToJsonElement(
        """
        {
          "id": "org.stremio.opensubtitlesv3",
          "version": "1.0.0",
          "name": "OpenSubtitles v3",
          "description": "Otomatik Türkçe ve çoklu dil altyazı desteği",
          "resources": ["subtitles"],
          "types": ["movie", "series"],
          "idPrefixes": ["tt"]
        }
        """.trimIndent(),
    ).jsonObject

    private fun defaultStreamAddonSummary(
        id: String,
        manifestId: String,
        name: String,
        description: String,
        manifestUrl: String,
        position: Int,
    ): InstalledAddonSummary = InstalledAddonSummary(
        id = id,
        manifestId = manifestId,
        manifestUrl = manifestUrl,
        manifest = json.parseToJsonElement(
            """
            {
              "id": "$manifestId",
              "version": "1.0.0",
              "name": "$name",
              "description": "$description",
              "resources": ["stream"],
              "types": ["movie", "series"],
              "idPrefixes": ["tt"]
            }
            """.trimIndent(),
        ).jsonObject,
        position = position,
        enabled = true,
    )

    private fun defaultStreamAddons(): List<InstalledAddonSummary> = listOf(
        defaultStreamAddonSummary(
            id = "addon-torrentio",
            manifestId = "com.stremio.torrentio.addon",
            name = "Torrentio",
            description = "Film ve diziler için torrent kaynak sağlayıcısı",
            manifestUrl = "https://torrentio.strem.fun/manifest.json",
            position = 2,
        ),
        defaultStreamAddonSummary(
            id = "addon-torrentsdb",
            manifestId = "com.torrentsdb.addon",
            name = "TorrentsDB",
            description = "Film ve diziler için TorrentsDB kaynak sağlayıcısı",
            manifestUrl = "https://torrentsdb.com/manifest.json",
            position = 3,
        ),
        defaultStreamAddonSummary(
            id = "addon-fenixflix",
            manifestId = "com.fenixflix.addon",
            name = "FenixFlix",
            description = "Film ve diziler için FenixFlix kaynak sağlayıcısı",
            manifestUrl = "https://fenixflix.fenixhub.online/manifest.json",
            position = 4,
        ),
        defaultStreamAddonSummary(
            id = "addon-peerflix-raw",
            manifestId = "com.peerflix.raw.addon",
            name = "Peerflix [RAW]",
            description = "Film ve diziler için Peerflix [RAW] kaynak sağlayıcısı",
            manifestUrl = "https://peerflix.mov/manifest.json",
            position = 5,
        ),
    )

    private fun defaultState(): LocalStandaloneState {
        val cinemeta = InstalledAddonSummary(
            id = "addon-cinemeta",
            manifestId = "com.linvo.cinemeta",
            manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
            manifest = defaultCinemetaManifest(),
            position = 0,
            enabled = true,
        )
        val openSubtitles = InstalledAddonSummary(
            id = "addon-opensubtitles-v3",
            manifestId = "org.stremio.opensubtitlesv3",
            manifestUrl = "https://opensubtitles-v3.strem.io/manifest.json",
            manifest = defaultOpenSubtitlesManifest(),
            position = 1,
            enabled = true,
        )
        return LocalStandaloneState(
            profiles = listOf(
                LocalProfileData(
                    id = LOCAL_DEFAULT_PROFILE_ID,
                    name = "Ana Profil",
                    avatarColor = "#E5A00D",
                    avatarUrl = "file:///android_asset/avatar/walter.webp",
                    addons = listOf(cinemeta, openSubtitles) + defaultStreamAddons(),
                ),
            ),
        )
    }

    private fun loadState(): LocalStandaloneState {
        val raw = store.get(LOCAL_STATE_KEY)
        val parsed = raw?.let { runCatching { json.decodeFromString<LocalStandaloneState>(it) }.getOrNull() }
        if (parsed != null && parsed.profiles.isNotEmpty()) {
            val seededKey = "sansar.default_stream_addons.v1"
            if (store.get(seededKey) != "1") {
                val defaults = defaultStreamAddons()
                val updated = parsed.copy(
                    profiles = parsed.profiles.map { profile ->
                        val existingUrls = profile.addons.map { it.manifestUrl.lowercase() }.toSet()
                        val missing = defaults.filter { it.manifestUrl.lowercase() !in existingUrls }
                        if (missing.isEmpty()) profile
                        else profile.copy(addons = profile.addons + missing)
                    },
                )
                store.put(seededKey, "1")
                return saveState(updated)
            }
            return parsed
        }
        store.put("sansar.default_stream_addons.v1", "1")
        return defaultState().also { saveState(it) }
    }

    private fun saveState(state: LocalStandaloneState): LocalStandaloneState {
        store.put(LOCAL_STATE_KEY, json.encodeToString(state))
        return state
    }

    private fun LocalProfileData.toSummary(parentalPin: String?): ProfileSummary = ProfileSummary(
        id = id,
        name = name,
        isKids = isKids,
        usesPrimaryAddons = addonSourceProfileId != null,
        avatarColor = avatarColor,
        avatarUrl = avatarUrl,
        homeRows = homeRows,
        collections = collections,
        addonSourceProfileId = addonSourceProfileId,
        hasPin = pin != null,
        lock = if (pin == null && parentalPin == null) null else "local-${pin.orEmpty()}-${parentalPin.orEmpty()}",
        ratingLimit = null,
    )

    private fun resolvedAddons(state: LocalStandaloneState, profile: LocalProfileData): List<InstalledAddonSummary> {
        val sourceId = profile.addonSourceProfileId
        val owner = if (sourceId != null) state.profiles.firstOrNull { it.id == sourceId } ?: profile else profile
        return owner.addons.sortedBy { it.position }
    }

    fun bootstrap(): BootstrapResponse {
        val state = loadState()
        return BootstrapResponse(
            households = listOf(
                HouseholdSummary(
                    id = LOCAL_HOUSEHOLD_ID,
                    name = "Sansar Prime",
                    role = "owner",
                    profiles = state.profiles.map { it.toSummary(state.parentalPin) },
                    hasParentalPin = state.parentalPin != null,
                ),
            ),
            user = AccountUser("yerel@sansarprime.app"),
            tmdbEnabled = false,
            tmdbListsEnabled = false,
        )
    }

    fun synchronizeProfile(profileId: String, progressOverride: List<ProgressSummary>? = null): ProfileSnapshot {
        val state = loadState()
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: state.profiles.first()
        val progressList = progressOverride ?: profile.progress
        return ProfileSnapshot(
            profileId = profile.id,
            addons = resolvedAddons(state, profile),
            library = profile.library,
            progress = progressList,
            history = progressByRecency(progressList),
            continueWatching = latestProgressByTitle(progressList.filter { it.continueWatching && !it.dismissed }),
            queue = profile.queue,
        )
    }

    fun createProfile(
        name: String,
        isKids: Boolean,
        avatarColor: String?,
        avatarUrl: String?,
        addonSourceProfileId: String? = null,
    ): ProfileSummary {
        val state = loadState()
        val sourceAddons = if (addonSourceProfileId == null) {
            state.profiles.firstOrNull()?.addons ?: defaultState().profiles.first().addons
        } else {
            emptyList()
        }
        val created = LocalProfileData(
            id = newId("profile"),
            name = name.trim().ifBlank { "Profil" },
            isKids = isKids,
            avatarColor = avatarColor ?: "#E5A00D",
            avatarUrl = avatarUrl,
            addonSourceProfileId = addonSourceProfileId,
            addons = sourceAddons,
        )
        val updated = saveState(state.copy(profiles = state.profiles + created))
        return created.toSummary(updated.parentalPin)
    }

    fun updateProfile(
        profileId: String,
        name: String,
        isKids: Boolean,
        avatarColor: String?,
        avatarUrl: String?,
    ): ProfileSummary {
        val state = loadState()
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id == profileId) {
                profile.copy(
                    name = name.trim().ifBlank { profile.name },
                    isKids = isKids,
                    avatarColor = avatarColor,
                    avatarUrl = avatarUrl,
                )
            } else {
                profile
            }
        }
        val updated = saveState(state.copy(profiles = updatedProfiles))
        return updated.profiles.first { it.id == profileId }.toSummary(updated.parentalPin)
    }

    fun unlockProfile(profileId: String, proof: PinProof) {
        val state = loadState()
        val profile = state.profiles.firstOrNull { it.id == profileId }
            ?: throw ServerRequestException("Profil bulunamadı", 404)
        val required = profile.pin ?: state.parentalPin ?: return
        val entered = when (proof) {
            is PinProof.Pin -> proof.pin
            is PinProof.Password -> proof.password
            PinProof.None -> ""
        }
        if (entered != required && entered != state.parentalPin) {
            throw ServerRequestException("Hatalı PIN", 403)
        }
    }

    fun savePin(path: String, pin: String?, proof: PinProof): List<ProfileSummary> {
        val state = loadState()
        val cleanPin = pin?.takeIf { it.isNotBlank() }
        val updated = if (path.contains("parental-pin")) {
            if (state.parentalPin != null && proof is PinProof.Pin && proof.pin != state.parentalPin) {
                throw ServerRequestException("Mevcut ebeveyn PIN'i hatalı", 403)
            }
            saveState(state.copy(parentalPin = cleanPin))
        } else {
            val profileId = path.substringAfter("/v1/profiles/").substringBefore("/pin")
            val target = state.profiles.firstOrNull { it.id == profileId }
                ?: throw ServerRequestException("Profil bulunamadı", 404)
            if (target.pin != null && proof is PinProof.Pin && proof.pin != target.pin && proof.pin != state.parentalPin) {
                throw ServerRequestException("Mevcut PIN hatalı", 403)
            }
            saveState(
                state.copy(
                    profiles = state.profiles.map {
                        if (it.id == profileId) it.copy(pin = cleanPin) else it
                    },
                ),
            )
        }
        return updated.profiles.map { it.toSummary(updated.parentalPin) }
    }

    fun addonCount(profileId: String): Int {
        val state = loadState()
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: return 0
        return resolvedAddons(state, profile).size
    }

    fun applyAddonChoice(profileId: String, choice: AddonChoice?) {
        val state = loadState()
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id != profileId) return@map profile
            when (choice?.action) {
                null -> profile.copy(addonSourceProfileId = null)
                AddonAction.Link -> profile.copy(addonSourceProfileId = choice.sourceId)
                AddonAction.Replace -> {
                    val src = state.profiles.firstOrNull { it.id == choice.sourceId }
                    profile.copy(addonSourceProfileId = null, addons = src?.addons ?: profile.addons)
                }
                AddonAction.Merge -> {
                    val src = state.profiles.firstOrNull { it.id == choice.sourceId }
                    val merged = (profile.addons + (src?.addons ?: emptyList()))
                        .distinctBy { it.manifestUrl }
                        .mapIndexed { idx, a -> a.copy(position = idx) }
                    profile.copy(addonSourceProfileId = null, addons = merged)
                }
            }
        }
        saveState(state.copy(profiles = updatedProfiles))
    }

    fun updateHomeRows(profileId: String, homeRows: List<HomeRowSetting>): ProfileSummary {
        val state = loadState()
        val updated = saveState(
            state.copy(
                profiles = state.profiles.map {
                    if (it.id == profileId) it.copy(homeRows = homeRows) else it
                },
            ),
        )
        return updated.profiles.first { it.id == profileId }.toSummary(updated.parentalPin)
    }

    fun saveCollection(profileId: String, collection: MediaCollection): ProfileSummary {
        val state = loadState()
        val updated = saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    val list = profile.collections.filterNot { it.id == collection.id } + collection
                    profile.copy(collections = list)
                },
            ),
        )
        return updated.profiles.first { it.id == profileId }.toSummary(updated.parentalPin)
    }

    fun deleteCollection(profileId: String, id: String) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(collections = profile.collections.filterNot { it.id == id })
                },
            ),
        )
    }

    suspend fun installAddon(profileId: String, rawUrl: String) {
        val normalized = normalizeManifestUrl(rawUrl)
        val response = runCatching { client.get(normalized) }.getOrElse { cause ->
            throw ServerRequestException(
                "Eklenti sunucusuna bağlanılamadı (${cause.message ?: "bağlantı hatası"}). Sunucu çevrimdışı veya erişilemiyor olabilir.",
                502,
            )
        }
        if (!response.status.isSuccess()) {
            throw ServerRequestException("Eklenti manifesti alınamadı (${response.status.value})", response.status.value)
        }
        val manifestObj = runCatching { json.parseToJsonElement(response.bodyAsText()).jsonObject }.getOrNull()
            ?: throw ServerRequestException("Geçersiz eklenti manifest JSON'u", 400)
        if (manifestObj.containsKey("scrapers") && !manifestObj.containsKey("resources")) {
            installNuvioRepository(profileId, normalized, manifestObj)
            return
        }
        val manifestId = manifestObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: manifestObj["name"]?.jsonPrimitive?.contentOrNull?.lowercase()?.replace(Regex("[^a-z0-9]+"), ".")?.trim('.')
            ?: "addon.${normalized.hashCode()}"

        val state = loadState()
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id != profileId) return@map profile
            val existing = profile.addons.filterNot { it.manifestUrl == normalized }
            val next = InstalledAddonSummary(
                id = newId("addon"),
                manifestId = manifestId,
                manifestUrl = normalized,
                manifest = manifestObj,
                position = existing.size,
                enabled = true,
            )
            profile.copy(addons = (existing + next).mapIndexed { idx, a -> a.copy(position = idx) })
        }
        saveState(state.copy(profiles = updatedProfiles))
    }

    private fun installNuvioRepository(profileId: String, manifestUrl: String, manifestObj: JsonObject) {
        val base = manifestUrl.substringBeforeLast('/', manifestUrl).trimEnd('/')
        val repoName = manifestObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Nuvio Sağlayıcıları"
        val scrapersArray = manifestObj["scrapers"] as? kotlinx.serialization.json.JsonArray
            ?: throw ServerRequestException("Nuvio deposunda sağlayıcı listesi bulunamadı", 400)
        val scrapers = scrapersArray.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val sid = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val sname = obj["name"]?.jsonPrimitive?.contentOrNull ?: sid
            val sdesc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val filename = obj["filename"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val scriptUrl = if (filename.startsWith("http://") || filename.startsWith("https://")) {
                filename
            } else {
                "$base/${filename.trimStart('/')}"
            }
            val supportedTypes = (obj["supportedTypes"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            val enabled = obj["enabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
            NuvioScraperEntry(
                id = sid,
                name = sname,
                description = sdesc,
                supportedTypes = supportedTypes,
                filename = filename,
                scriptUrl = scriptUrl,
                enabled = enabled,
            )
        }
        if (scrapers.isEmpty()) {
            throw ServerRequestException("Bu Nuvio deposunda kullanılabilir sağlayıcı bulunamadı", 400)
        }
        val repoId = newId("nuvio")
        val localManifestUrl = "local://nuvio/$repoId/manifest.json"
        val addonManifest = buildJsonObject {
            put("id", "local.nuvio.$repoId")
            put("version", manifestObj["version"]?.jsonPrimitive?.contentOrNull ?: "1.0.0")
            put("name", "$repoName (Nuvio)")
            put("description", "${scrapers.size} Nuvio sağlayıcısı kuruldu")
            put("sourceUrl", manifestUrl)
            putJsonArray("resources") { add(JsonPrimitive("stream")) }
            putJsonArray("types") {
                add(JsonPrimitive("movie"))
                add(JsonPrimitive("series"))
            }
            putJsonArray("idPrefixes") {
                add(JsonPrimitive("tt"))
                add(JsonPrimitive("tmdb:"))
            }
        }
        val state = loadState()
        val updatedRepos = state.nuvioRepos.filterNot { it.manifestUrl == manifestUrl } + NuvioRepositoryConfig(
            id = repoId,
            name = repoName,
            manifestUrl = manifestUrl,
            scrapers = scrapers,
        )
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id != profileId) return@map profile
            val existing = profile.addons.filterNot { it.manifestUrl == localManifestUrl }
            val next = InstalledAddonSummary(
                id = "addon-$repoId",
                manifestId = "local.nuvio.$repoId",
                manifestUrl = localManifestUrl,
                manifest = addonManifest,
                position = existing.size,
                enabled = true,
            )
            profile.copy(addons = (existing + next).mapIndexed { idx, a -> a.copy(position = idx) })
        }
        saveState(state.copy(nuvioRepos = updatedRepos, profiles = updatedProfiles))
    }

    suspend fun nuvioStreams(
        addon: InstalledAddonSummary,
        type: String,
        videoId: String,
        tmdbId: String?,
    ): List<StreamSource> {
        val repoId = addon.manifestUrl.removePrefix("local://nuvio/").substringBefore("/")
        val repo = loadState().nuvioRepos.firstOrNull { it.id == repoId } ?: return emptyList()
        val nuvioType = if (type == "series") "tv" else "movie"
        val parts = videoId.split(':')
        val season = if (type == "series") parts.getOrNull(1)?.toIntOrNull() else null
        val episode = if (type == "series") parts.getOrNull(2)?.toIntOrNull() else null
        val lookupId = tmdbId?.takeIf { it.isNotBlank() } ?: parts.firstOrNull().orEmpty()
        val activeScrapers = repo.scrapers.filter { scraper ->
            scraper.enabled && (scraper.supportedTypes.isEmpty() || nuvioType in scraper.supportedTypes || type in scraper.supportedTypes)
        }.take(10)
        return coroutineScope {
            activeScrapers.map { scraper ->
                async {
                    val code = nuvioScriptCache[scraper.scriptUrl] ?: runCatching {
                        val resp = client.get(scraper.scriptUrl)
                        if (resp.status.isSuccess()) resp.bodyAsText() else null
                    }.getOrNull()?.also { nuvioScriptCache[scraper.scriptUrl] = it } ?: return@async emptyList()
                    val items = runCatching {
                        executeNuvioScraper(code, lookupId, nuvioType, season, episode)
                    }.getOrDefault(emptyList())
                    items.map { item ->
                        StreamSource(
                            addonId = addon.id,
                            addonName = "Nuvio · ${scraper.name}",
                            stream = item,
                        )
                    }
                }
            }.flatMap { it.await() }
        }
    }

    suspend fun installIptvSource(
        profileId: String,
        name: String,
        rawUrl: String,
        username: String = "",
        password: String = "",
    ) {
        val channels = fetchIptvPlaylist(client, rawUrl, username, password)
        val id = newId("iptv")
        val sourceTitle = name.trim().ifBlank { "IPTV Kanal Listesi" }
        val manifestUrl = "local://iptv/$id/manifest.json"
        val groups = channels.mapNotNull { it.group }.distinct().take(30)
        val manifestObj = buildJsonObject {
            put("id", "local.iptv.$id")
            put("version", "1.0.0")
            put("name", sourceTitle)
            put("description", "${channels.size} canlı TV kanalı yüklendi")
            putJsonArray("resources") {
                add(JsonPrimitive("catalog"))
                add(JsonPrimitive("meta"))
                add(JsonPrimitive("stream"))
            }
            putJsonArray("types") {
                add(JsonPrimitive("tv"))
            }
            putJsonArray("idPrefixes") {
                add(JsonPrimitive("iptv:"))
                add(JsonPrimitive("xtream:"))
            }
            putJsonArray("catalogs") {
                add(
                    buildJsonObject {
                        put("type", "tv")
                        put("id", "iptv_tv")
                        put("name", "$sourceTitle · Canlı TV")
                        putJsonArray("extra") {
                            add(
                                buildJsonObject {
                                    put("name", "genre")
                                    put("isRequired", false)
                                    putJsonArray("options") {
                                        groups.forEach { add(JsonPrimitive(it)) }
                                    }
                                },
                            )
                        }
                    },
                )
            }
        }
        val state = loadState()
        val updatedSources = state.iptvSources + IptvSourceConfig(
            id = id,
            name = sourceTitle,
            sourceUrl = rawUrl.trim(),
            channels = channels,
        )
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id != profileId) return@map profile
            val next = InstalledAddonSummary(
                id = "addon-$id",
                manifestId = "local.iptv.$id",
                manifestUrl = manifestUrl,
                manifest = manifestObj,
                position = profile.addons.size,
                enabled = true,
            )
            profile.copy(addons = (profile.addons + next).mapIndexed { idx, a -> a.copy(position = idx) })
        }
        saveState(state.copy(iptvSources = updatedSources, profiles = updatedProfiles))
    }

    fun iptvCatalog(manifestUrl: String, type: String, genre: String? = null, skip: Int = 0): List<CatalogItem> {
        val id = manifestUrl.removePrefix("local://iptv/").substringBefore("/")
        val source = loadState().iptvSources.firstOrNull { it.id == id } ?: return emptyList()
        return source.channels
            .filter { it.type == type && (genre.isNullOrBlank() || it.group == genre) }
            .drop(skip)
            .take(100)
            .map { ch ->
                CatalogItem(
                    id = ch.id,
                    type = ch.type,
                    name = ch.name,
                    poster = ch.logo,
                    background = ch.logo,
                    description = ch.group,
                )
            }
    }

    fun iptvMeta(id: String): MetaItem? {
        val ch = loadState().iptvSources.asSequence().flatMap { it.channels.asSequence() }.firstOrNull { it.id == id } ?: return null
        return MetaItem(
            id = ch.id,
            type = ch.type,
            name = ch.name,
            poster = ch.logo,
            background = ch.logo,
            description = ch.group ?: "IPTV Canlı Yayın",
        )
    }

    fun iptvStreams(addon: InstalledAddonSummary, videoId: String): List<StreamSource> {
        val ch = loadState().iptvSources.asSequence().flatMap { it.channels.asSequence() }.firstOrNull { it.id == videoId } ?: return emptyList()
        val addonName = addon.manifest["name"]?.jsonPrimitive?.contentOrNull ?: "IPTV"
        return listOf(
            StreamSource(
                addonId = addon.id,
                addonName = addonName,
                stream = StreamItem(
                    name = addonName,
                    title = ch.name,
                    url = ch.url,
                ),
            ),
        )
    }

    fun setAddonEnabled(profileId: String, addonId: String, enabled: Boolean) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(
                        addons = profile.addons.map { if (it.id == addonId) it.copy(enabled = enabled) else it },
                    )
                },
            ),
        )
    }

    fun moveAddon(profileId: String, addonId: String, position: Int) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    val list = profile.addons.sortedBy { it.position }.toMutableList()
                    val oldIdx = list.indexOfFirst { it.id == addonId }
                    if (oldIdx < 0) return@map profile
                    val item = list.removeAt(oldIdx)
                    list.add(position.coerceIn(0, list.size), item)
                    profile.copy(addons = list.mapIndexed { idx, a -> a.copy(position = idx) })
                },
            ),
        )
    }

    fun removeAddon(profileId: String, addonId: String) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(
                        addons = profile.addons.filterNot { it.id == addonId }.mapIndexed { idx, a -> a.copy(position = idx) },
                    )
                },
            ),
        )
    }

    fun replaceQueue(profileId: String, items: List<PlaybackQueueItem>) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { if (it.id == profileId) it.copy(queue = items) else it },
            ),
        )
    }

    fun saveLibraryItem(profileId: String, item: CatalogItem, runtime: String?): LibraryItemSummary {
        val summary = LibraryItemSummary(
            id = item.id,
            type = item.type,
            name = item.name,
            poster = item.poster,
            background = item.background,
            description = item.description,
            releaseInfo = item.releaseInfo,
            runtime = runtime,
            updatedAt = nowIso(),
        )
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    val filtered = profile.library.filterNot { it.id == item.id && it.type == item.type }
                    profile.copy(library = listOf(summary) + filtered)
                },
            ),
        )
        return summary
    }

    fun removeLibraryItem(profileId: String, mediaType: String, mediaId: String) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(library = profile.library.filterNot { it.type == mediaType && it.id == mediaId })
                },
            ),
        )
    }

    fun loadProgress(profileId: String, videoId: String): ProgressSummary? {
        val state = loadState()
        return state.profiles.firstOrNull { it.id == profileId }?.progress?.firstOrNull { it.videoId == videoId }
    }

    fun saveProgress(
        profileId: String,
        videoId: String,
        mediaType: String,
        mediaId: String,
        name: String,
        poster: String?,
        videoTitle: String?,
        season: Int?,
        episode: Int?,
        positionMs: Long,
        durationMs: Long,
        playbackSource: PlaybackSource?,
        clearPlaybackSource: Boolean,
        watched: Boolean?,
    ): ProgressSummary {
        val state = loadState()
        val nextRev = state.revision + 1
        var result: ProgressSummary? = null
        val updatedProfiles = state.profiles.map { profile ->
            if (profile.id != profileId) return@map profile
            val prev = profile.progress.firstOrNull { it.videoId == videoId }
            val isWatched = watched ?: (durationMs > 0 && positionMs >= (durationMs * 0.9).toLong())
            val item = ProgressSummary(
                videoId = videoId,
                mediaType = mediaType,
                mediaId = mediaId,
                name = name,
                poster = poster ?: prev?.poster,
                videoTitle = videoTitle ?: prev?.videoTitle,
                season = season ?: prev?.season,
                episode = episode ?: prev?.episode,
                positionMs = positionMs,
                durationMs = durationMs,
                watched = isWatched,
                dismissed = false,
                continueWatching = !isWatched && positionMs > 0,
                playbackSource = if (clearPlaybackSource) null else (playbackSource ?: prev?.playbackSource),
                updatedAt = nowIso(),
                revision = nextRev,
            )
            result = item
            profile.copy(progress = profile.progress.filterNot { it.videoId == videoId } + item)
        }
        saveState(state.copy(revision = nextRev, profiles = updatedProfiles))
        return result!!
    }

    fun setProgressWatched(
        profileId: String,
        progress: ProgressSummary?,
        item: CatalogItem,
        video: VideoItem?,
        watched: Boolean,
    ): ProgressSummary {
        val videoId = progress?.videoId ?: video?.id ?: item.id
        return saveProgress(
            profileId = profileId,
            videoId = videoId,
            mediaType = progress?.mediaType ?: item.type,
            mediaId = progress?.mediaId ?: item.id,
            name = progress?.name ?: item.name,
            poster = progress?.poster ?: item.poster,
            videoTitle = progress?.videoTitle ?: video?.title,
            season = progress?.season ?: video?.season,
            episode = progress?.episode ?: video?.episode,
            positionMs = if (watched) 0L else (progress?.positionMs ?: 0L),
            durationMs = progress?.durationMs ?: 0L,
            playbackSource = progress?.playbackSource,
            clearPlaybackSource = false,
            watched = watched,
        )
    }

    fun setProgressDismissed(profileId: String, videoId: String, dismissed: Boolean) {
        val state = loadState()
        val nextRev = state.revision + 1
        saveState(
            state.copy(
                revision = nextRev,
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(
                        progress = profile.progress.map {
                            if (it.videoId == videoId) it.copy(dismissed = dismissed, revision = nextRev, updatedAt = nowIso()) else it
                        },
                    )
                },
            ),
        )
    }

    fun deleteProgress(profileId: String, videoId: String) {
        val state = loadState()
        saveState(
            state.copy(
                profiles = state.profiles.map { profile ->
                    if (profile.id != profileId) return@map profile
                    profile.copy(progress = profile.progress.filterNot { it.videoId == videoId })
                },
            ),
        )
    }

    fun applyProgressOperation(profileId: String, operation: ProgressOperation): ProgressOperationResult {
        val id = operation.identity
        val vid = id.videoId ?: id.mediaId
        when (operation) {
            is ProgressOperation.Upsert -> {
                saveProgress(
                    profileId = profileId,
                    videoId = vid,
                    mediaType = id.mediaType,
                    mediaId = id.mediaId,
                    name = operation.name,
                    poster = operation.poster,
                    videoTitle = operation.videoTitle,
                    season = id.season,
                    episode = id.episode,
                    positionMs = operation.positionMs,
                    durationMs = operation.durationMs,
                    playbackSource = operation.playbackSource,
                    clearPlaybackSource = false,
                    watched = operation.watched,
                )
            }
            is ProgressOperation.DismissTitle -> setProgressDismissed(profileId, vid, true)
            is ProgressOperation.RestoreTitle -> setProgressDismissed(profileId, vid, false)
            is ProgressOperation.DeleteEpisode -> deleteProgress(profileId, vid)
            is ProgressOperation.DeleteTitle -> {
                val state = loadState()
                saveState(
                    state.copy(
                        profiles = state.profiles.map { profile ->
                            if (profile.id != profileId) return@map profile
                            profile.copy(progress = profile.progress.filterNot { it.mediaId == id.mediaId && it.mediaType == id.mediaType })
                        },
                    ),
                )
            }
        }
        val state = loadState()
        return ProgressOperationResult(accepted = true, generation = 1L, revision = state.revision)
    }

    fun progressSnapshotPage(profileId: String): ProgressSnapshotPage {
        val state = loadState()
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: state.profiles.first()
        return ProgressSnapshotPage(
            generation = 1L,
            boundary = state.revision,
            items = profile.progress,
            nextAfterVideoId = null,
        )
    }

    fun progressChanges(): ProgressChangesPage {
        val state = loadState()
        return ProgressChangesPage(
            generation = 1L,
            events = emptyList(),
            nextCursor = state.revision,
            hasMore = false,
        )
    }
}
