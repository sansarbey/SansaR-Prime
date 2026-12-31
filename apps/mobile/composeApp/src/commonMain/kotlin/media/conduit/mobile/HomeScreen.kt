package media.conduit.mobile

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import media.conduit.mobile.account.*

/**
 * What one profile's Home last showed. It outlives the screen, so coming back does not start from nothing.
 * It starts with the [saved] rows of the last launch and hands new ones to [save].
 */
internal class HomeScreenCache(
    saved: SavedHome? = null,
    private val save: (SavedHome) -> Unit = {},
) {
    /** With saved rows Home is there within a few frames, too soon for a loading screen. */
    val startsWithRows = saved != null
    val result = mutableStateOf(saved?.let { HomeCatalogResult(it.rows, failedRequests = 0) })
    val loading = mutableStateOf(false)
    val catalogError = mutableStateOf<String?>(null)
    val continueWatching = mutableStateOf<List<ContinueWatchingEntry>?>(null)
    /** The wide pictures Continue Watching last showed, by [titleKey]. Asking the add-ons for them takes a while. */
    var pictures = saved?.pictures.orEmpty()
        private set

    suspend fun keepPictures(entries: List<ContinueWatchingEntry>) {
        val shown = entries.mapNotNull { entry -> entry.picture?.let { titleKey(entry.item.type, entry.item.id) to it } }.toMap()
        if (shown == pictures) return
        pictures = shown
        saveRows()
    }

    private suspend fun saveRows() = withContext(Dispatchers.Default) {
        result.value?.let { save(SavedHome(it.catalogs, pictures)) }
    }

    suspend fun load(api: ConduitApi, addons: List<InstalledAddonSummary>, homeRows: List<HomeRowSetting>) {
        loading.value = true
        catalogError.value = null
        try {
            api.loadHomeCatalogs(addons, homeRows, result.value?.catalogs.orEmpty()).collect { result.value = it }
            // A row that fails is left out quietly. Only a Home with no rows at all says so.
            val home = result.value
            if (home != null && home.failedRequests > 0 && home.catalogs.all { it.items.isEmpty() }) {
                catalogError.value = "Ana sayfa yüklenemedi"
            }
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            catalogError.value = cause.message ?: "Kataloglar yüklenemedi"
        }
        loading.value = false
        saveRows()
    }
}

@Composable
internal fun HomeScreen(
    sync: ProfileSyncState,
    api: ConduitApi,
    homeRows: List<HomeRowSetting>,
    collections: List<MediaCollection>?,
    onSelect: (CatalogItem, String?) -> Unit,
    onSelectContinueWatching: (CatalogItem, String?) -> Unit,
    onSelectContinueWatchingDetails: (CatalogItem) -> Unit,
    onMutation: suspend (ProfileMutation) -> Result<Unit>,
    onOpenContinueWatching: () -> Unit,
    onOpenDiscover: (DiscoverSelection) -> Unit,
    onRetrySync: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    cache: HomeScreenCache = remember { HomeScreenCache() },
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val result by cache.result
    val loading by cache.loading
    val catalogError by cache.catalogError
    var actionTarget by remember { mutableStateOf<MediaActionTarget?>(null) }
    val metadataCache = rememberWatchMetadataCache(api, sync.snapshot?.addons.orEmpty())

    var reloads by remember { mutableIntStateOf(0) }
    // A key change cancels the previous load, so an older, slower load never replaces newer rows.
    LaunchedEffect(sync.snapshot?.profileId, sync.snapshot?.addons, homeRows, collections, reloads) {
        val addons = sync.snapshot?.addons ?: return@LaunchedEffect
        cache.load(api, addons.withCollections(collections), homeRows)
    }

    val continueWatching = rememberVisibleContinueWatching(sync.snapshot, metadataCache, active, sync.offline, cache)
    val catalogs = remember(result) { result?.catalogs.orEmpty().filter { it.items.isNotEmpty() } }
    val allowed = rememberAllowedRows(catalogs, CHECKED_PER_HOME_ROW)
    val visibleCatalogs = allowed.items
    val posterWatches = rememberPosterWatches(
        remember(visibleCatalogs) { visibleCatalogs.flatMap { it.items } }, sync.snapshot, metadataCache,
    )
    // A changed age limit may rule out the title on screen.
    val hero = key(LocalAgeLimit.current) { rememberHeroTitle(visibleCatalogs, active) }
    KeepHomeAtTop(
        listState,
        rowKeys = listOf(hero != null, sync.offline, sync.issue != null, continueWatching.isNullOrEmpty(), loading, catalogError) + visibleCatalogs.map { it.key },
    )
    val continueRowState = rememberHomeRowState(continueWatching.orEmpty().map { progressTitleUiKey(it.progress) })
    val top10Movies = remember(visibleCatalogs) {
        val movieCatalogs = visibleCatalogs.filter { it.type == "movie" }
        val preferred = movieCatalogs.firstOrNull {
            it.catalogId.equals("top", ignoreCase = true) ||
                it.catalogId.contains("trending", ignoreCase = true) ||
                it.title.contains("trend", ignoreCase = true) ||
                it.title.contains("hafta", ignoreCase = true)
        } ?: movieCatalogs.firstOrNull()
        preferred?.items?.take(10).orEmpty()
    }
    val top10Series = remember(visibleCatalogs) {
        val seriesCatalogs = visibleCatalogs.filter { it.type == "series" }
        val preferred = seriesCatalogs.firstOrNull {
            it.catalogId.equals("top", ignoreCase = true) ||
                it.catalogId.contains("trending", ignoreCase = true) ||
                it.title.contains("trend", ignoreCase = true) ||
                it.title.contains("hafta", ignoreCase = true)
        } ?: seriesCatalogs.firstOrNull()
        preferred?.items?.take(10).orEmpty()
    }
    var pendingFocusedItem by remember { mutableStateOf<CatalogItem?>(null) }
    var displayedFocusedItem by remember { mutableStateOf<CatalogItem?>(null) }
    LaunchedEffect(pendingFocusedItem) {
        val next = pendingFocusedItem ?: return@LaunchedEffect
        delay(160L)
        displayedFocusedItem = next
    }
    val activeHero = displayedFocusedItem ?: hero ?: visibleCatalogs.firstOrNull()?.items?.firstOrNull()
    var activeHeroDescription by remember(activeHero?.id) { mutableStateOf(activeHero?.description) }
    LaunchedEffect(activeHero?.id, activeHero?.description) {
        val raw = activeHero?.description
        if (raw.isNullOrBlank()) {
            activeHeroDescription = null
        } else {
            activeHeroDescription = api.translateTextToTurkish(raw) ?: raw
        }
    }
    Box(modifier.fillMaxSize().background(Color(0xFF09090B))) {
        val backdropUrl = activeHero?.background?.takeIf(String::isNotBlank) ?: activeHero?.poster
        if (!backdropUrl.isNullOrBlank()) {
            Crossfade(
                targetState = backdropUrl,
                animationSpec = tween(420),
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.72f).align(Alignment.TopCenter),
                label = "nuvio-backdrop",
            ) { url ->
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(
                                0f to Color(0xFF09090B),
                                0.36f to Color(0xDD09090B),
                                0.68f to Color(0x5509090B),
                                1f to Color(0x2209090B),
                            ),
                        ),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to Color(0x3309090B),
                                0.45f to Color(0x8809090B),
                                0.78f to Color(0xEE09090B),
                                1f to Color(0xFF09090B),
                            ),
                        ),
                    )
                }
            }
        }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 0.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        activeHero?.let { item ->
            item(key = "hero") {
                val saved = sync.snapshot?.library.orEmpty().any { it.type == item.type && it.id == item.id }
                val scope = rememberCoroutineScope()
                NuvioHomeBanner(
                    item = item,
                    descriptionTr = activeHeroDescription,
                    saved = saved,
                    onOpen = { onSelect(item, null) },
                    onSave = { scope.launch { onMutation(ProfileMutation.SetLibrary(item, !saved)) } },
                )
            }
        }
        if (sync.offline) {
            item(key = "sync") { StatusPill("Offline · showing saved activity", MaterialTheme.colorScheme.tertiary, Modifier.padding(horizontal = PageGutter)) }
        } else if (sync.issue != null) {
            item(key = "sync") { SyncStatusRow(sync, onRetrySync) }
        }
        if (!continueWatching.isNullOrEmpty()) {
            item(key = "continue") {
                Shelf("İzlemeye Devam Et", onOpenContinueWatching) {
                    LazyRow(state = continueRowState, contentPadding = PaddingValues(horizontal = PageGutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(continueWatching, key = { progressTitleUiKey(it.progress) }) { entry ->
                            LaunchedEffect(entry.item.type, entry.item.id, sync.offline) {
                                metadataCache.load(entry.item, includeMovies = true)
                            }
                            ContinueWatchingCard(
                                entry = entry,
                                onClick = { onSelectContinueWatching(entry.item, entry.targetVideoId) },
                                onActions = {
                                    actionTarget = MediaActionTarget(
                                        entry.item,
                                        MediaActionContext.Continue,
                                        entry.progress,
                                        entry.presentation.video,
                                        canPlay = entry.targetVideoId != null,
                                    )
                                },
                                // A step larger than the poster shelves so the row leads Home, with the next card peeking.
                                modifier = Modifier.width(256.dp),
                            )
                        }
                    }
                }
            }
        }
        if (visibleCatalogs.isEmpty() && (loading || allowed.checking)) {
            item(key = "loading") { CatalogSkeleton() }
        }
        catalogError?.let { message ->
            item(key = "error") {
                Surface(color = SettingsGroupColor, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(horizontal = PageGutter).fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(message, color = MaterialTheme.colorScheme.onSurface)
                        ConduitButton(DialogAction("Tekrar Dene") { reloads++ })
                    }
                }
            }
        }
        val top10InsertIndex = minOf(2, visibleCatalogs.size)
        visibleCatalogs.forEachIndexed { catalogIndex, catalog ->
            item(key = catalog.key) {
                Shelf(
                    catalog.title,
                    onSeeAll = {
                        onOpenDiscover(
                            DiscoverSelection(
                                addonId = catalog.addonId,
                                type = catalog.type,
                                catalogId = catalog.catalogId,
                            ),
                        )
                    },
                ) {
                    val itemKeys = remember(catalog) { catalog.items.map { "${catalog.key}:${it.type}:${it.id}" } }
                    LazyRow(state = rememberHomeRowState(itemKeys), contentPadding = PaddingValues(horizontal = PageGutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(catalog.items, key = { "${catalog.key}:${it.type}:${it.id}" }) { item ->
                            NuvioExpandablePosterCard(
                                item = item,
                                watch = posterWatches[titleKey(item.type, item.id)],
                                metadataCache = metadataCache,
                                onFocus = { pendingFocusedItem = it },
                                onClick = { onSelect(item, null) },
                                onActions = { actionTarget = MediaActionTarget(item, MediaActionContext.Browse, latestProgress(sync.snapshot, item)) },
                            )
                        }
                    }
                }
            }
            if (catalogIndex + 1 == top10InsertIndex) {
                if (top10Movies.isNotEmpty()) {
                    item(key = "top10-movies") {
                        Top10Shelf(
                            title = "Haftanın En İyi 10 Filmi",
                            items = top10Movies,
                            posterWatches = posterWatches,
                            metadataCache = metadataCache,
                            snapshot = sync.snapshot,
                            onFocus = { pendingFocusedItem = it },
                            onSelect = { onSelect(it, null) },
                            onActions = { actionTarget = MediaActionTarget(it, MediaActionContext.Browse, latestProgress(sync.snapshot, it)) },
                        )
                    }
                }
                if (top10Series.isNotEmpty()) {
                    item(key = "top10-series") {
                        Top10Shelf(
                            title = "Haftanın En İyi 10 Dizisi",
                            items = top10Series,
                            posterWatches = posterWatches,
                            metadataCache = metadataCache,
                            snapshot = sync.snapshot,
                            onFocus = { pendingFocusedItem = it },
                            onSelect = { onSelect(it, null) },
                            onActions = { actionTarget = MediaActionTarget(it, MediaActionContext.Browse, latestProgress(sync.snapshot, it)) },
                        )
                    }
                }
            }
        }
        // Only once every row has answered and Continue Watching is known to be empty.
        if (!loading && sync.snapshot != null && result != null && continueWatching?.isEmpty() == true && visibleCatalogs.isEmpty()) {
            item(key = "empty") {
                if (catalogs.isNotEmpty()) {
                    if (!allowed.checking) Text(allowed.notice, Modifier.padding(horizontal = PageGutter), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else ElevatedCard(Modifier.padding(horizontal = PageGutter)) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Ana sayfanız hazır", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Göz atmaya başlamak için Ayarlar → Eklentiler bölümünden katalog içeren bir eklenti kurun veya etkinleştirin.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    }
    MediaActionSheet(
        target = actionTarget,
        snapshot = sync.snapshot,
        metadataCache = metadataCache,
        onDismiss = { actionTarget = null },
        onPlay = { target ->
            onSelect(target.item, target.video?.id ?: target.progress?.videoId)
        },
        onDetails = { target ->
            if (target.context == MediaActionContext.Continue) {
                onSelectContinueWatchingDetails(target.item)
            } else {
                onSelect(target.item, null)
            }
        },
        onMutation = onMutation,
    )
}

/**
 * Home rows arrive in any order. Once scrolled, a list holds its place by row key. At the very top this
 * keeps it at the top when [rowKeys] change, so a first row that arrives late is not hidden above the screen.
 */
@Composable
internal fun KeepHomeAtTop(listState: LazyListState, rowKeys: List<Any?>) {
    DisposableEffect(rowKeys) {
        if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
        onDispose { }
    }
}

/**
 * State for a Home row that stays where the viewer left it. A wider screen cannot scroll a row as far, so the
 * landscape player would otherwise move a row back from its end. When [itemKeys] change, the row follows its first
 * visible title, except when that title moved to the front. A row at its start stays there and shows what is new.
 */
@Composable
internal fun rememberHomeRowState(itemKeys: List<String>): LazyListState {
    val state = rememberLazyListState()
    val width = LocalWindowInfo.current.containerSize.width
    // Saved, because a catalog row can leave the screen between two turns.
    val place = rememberSaveable(saver = HomeRowPlace.Saver) { HomeRowPlace(width) }
    // Runs before the row is measured, so the first frame after a change is already in place.
    DisposableEffect(width, itemKeys) {
        place.restore(state, width, itemKeys)
        onDispose { }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { scrolling -> if (scrolling) place.heldWidth = null }
    }
    return state
}

/** Where a row was before the screen turned. It counts until the screen is [heldWidth] again or the viewer scrolls. */
private class HomeRowPlace(
    var width: Int,
    var heldWidth: Int? = null,
    var index: Int = 0,
    var offset: Int = 0,
) {
    private var keys = emptyList<String>()

    fun restore(state: LazyListState, newWidth: Int, itemKeys: List<String>) {
        val turned = newWidth != width
        if (heldWidth == null) {
            index = state.firstVisibleItemIndex
            offset = state.firstVisibleItemScrollOffset
            if (turned) heldWidth = width
        }
        val atStart = index == 0 && offset == 0
        val followed = itemKeys.indexOf(keys.getOrNull(index))
        // First now, but the old first title is still here: it moved, the titles before it were not removed.
        val movedToFront = followed == 0 && keys.first() in itemKeys
        if (!atStart && followed >= 0 && !movedToFront) index = followed
        // Asking for a position stops a scroll. A moving row already follows its first visible title.
        if (turned || atStart || !state.isScrollInProgress) state.requestScrollToItem(index, offset)
        if (newWidth == heldWidth) heldWidth = null
        width = newWidth
        keys = itemKeys
    }

    companion object {
        val Saver = listSaver<HomeRowPlace, Int?>(
            save = { listOf(it.width, it.heldWidth, it.index, it.offset) },
            restore = { HomeRowPlace(it[0]!!, it[1], it[2]!!, it[3]!!) },
        )
    }
}

@Composable
private fun NuvioHomeBanner(
    item: CatalogItem,
    descriptionTr: String?,
    saved: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(236.dp)
            .padding(start = PageGutter, end = PageGutter, top = 16.dp, bottom = 8.dp)
            .widthIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
    ) {
        val logoUrl = item.logo?.takeIf(String::isNotBlank)
        if (logoUrl != null) {
            AsyncImage(
                model = logoUrl,
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                modifier = Modifier.heightIn(max = 68.dp).widthIn(max = 280.dp),
            )
        } else {
            Text(
                text = item.name,
                color = Color.White,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = buildString {
                    append(if (item.type == "series") "Dizi" else "Film")
                    item.releaseInfo?.takeIf(String::isNotBlank)?.let {
                        append("  •  ")
                        append(it.take(4))
                    }
                },
                color = Color(0xFFD4D4D8),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
            ratingLabel(item.imdbRating)?.let { rating ->
                Row(
                    modifier = Modifier
                        .background(Color(0xFFF5C518), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "IMDb",
                        color = Color.Black,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Black,
                    )
                }
                Text(
                    text = rating,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        descriptionTr?.takeIf(String::isNotBlank)?.let { desc ->
            Text(
                text = desc,
                color = Color(0xFFE4E4E7),
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 480.dp),
            )
        }
        Row(
            modifier = Modifier.padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onOpen,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Rounded.Info, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Detaylar", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            FilledTonalButton(
                onClick = onSave,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = Color.White.copy(alpha = 0.16f),
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (saved) "Kaydedildi" else "Kitaplığım", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun NuvioExpandablePosterCard(
    item: CatalogItem,
    watch: PosterWatch?,
    metadataCache: WatchMetadataCache,
    onFocus: (CatalogItem) -> Unit,
    onClick: () -> Unit,
    onActions: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(isFocused) {
        expanded = false
        if (isFocused) {
            delay(3_000L)
            expanded = true
        }
    }
    val cardWidth by animateDpAsState(
        targetValue = if (expanded) 244.dp else 112.dp,
        animationSpec = tween(380, easing = FastOutSlowInEasing),
        label = "nuvio-card-width",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) Color.White else Color.Transparent,
        animationSpec = tween(160),
        label = "nuvio-card-border",
    )
    val focusScale by animateFloatAsState(
        targetValue = if (isFocused && !expanded) 1.04f else 1f,
        animationSpec = tween(160),
        label = "nuvio-card-scale",
    )
    Box(
        modifier = Modifier
            .width(cardWidth)
            .height(216.dp)
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
            .onFocusChanged { state ->
                val f = state.isFocused || state.hasFocus
                if (f != isFocused) {
                    isFocused = f
                    if (f) onFocus(item)
                }
            }
            .border(2.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(3.dp)
            .clip(RoundedCornerShape(8.dp)),
    ) {
        if (expanded) {
            val wideArt = item.background?.takeIf(String::isNotBlank) ?: item.poster
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF18181B))
                    .focusable()
                    .combinedClickable(onClick = onClick, onLongClick = onActions),
            ) {
                AsyncImage(
                    model = wideArt,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to Color.Black.copy(alpha = 0.2f),
                            1f to Color.Black.copy(alpha = 0.88f),
                        ),
                    ),
                )
                PosterRating(
                    label = ratingLabel(item.imdbRating),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                )
                Column(
                    Modifier.align(Alignment.BottomStart).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.name,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    item.releaseInfo?.takeIf(String::isNotBlank)?.let {
                        Text(
                            text = it,
                            color = Color(0xFFD4D4D8),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        } else {
            RichPosterCard(
                item = item,
                caption = item.releaseInfo ?: typeLabel(item.type),
                watch = watch,
                metadataCache = metadataCache,
                onClick = onClick,
                onActions = onActions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Top10Shelf(
    title: String,
    items: List<CatalogItem>,
    posterWatches: Map<String, PosterWatch>,
    metadataCache: WatchMetadataCache,
    snapshot: ProfileSnapshot?,
    onFocus: (CatalogItem) -> Unit = {},
    onSelect: (CatalogItem) -> Unit,
    onActions: (CatalogItem) -> Unit,
) {
    Shelf(title) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = PageGutter),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(items, key = { index, item -> "top10:${item.type}:${item.id}:$index" }) { index, item ->
                val rank = index + 1
                val numberSize = if (rank >= 10) 68.sp else 84.sp
                Box(
                    modifier = Modifier.width(if (rank >= 10) 178.dp else 162.dp).height(212.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 4.dp, bottom = 38.dp),
                    ) {
                        Text(
                            text = rank.toString(),
                            style = TextStyle(
                                fontSize = numberSize,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFF09090B),
                                letterSpacing = (-6).sp,
                            ),
                        )
                        Text(
                            text = rank.toString(),
                            style = TextStyle(
                                fontSize = numberSize,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFFA1A1AA),
                                letterSpacing = (-6).sp,
                                drawStyle = Stroke(width = 4f),
                            ),
                        )
                    }
                    RichPosterCard(
                        item = item,
                        caption = item.releaseInfo ?: typeLabel(item.type),
                        watch = posterWatches[titleKey(item.type, item.id)],
                        metadataCache = metadataCache,
                        onClick = { onSelect(item) },
                        onActions = { onActions(item) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .zIndex(1f)
                            .width(112.dp)
                            .onFocusChanged { if (it.isFocused || it.hasFocus) onFocus(item) },
                    )
                }
            }
        }
    }
}

/**
 * A titled row of posters, shared by Home and search. The title sits close to its row so each shelf
 * reads as one unit; [source] adds quiet attribution and [onSeeAll] a compact link.
 */
@Composable
internal fun Shelf(title: String, onSeeAll: (() -> Unit)? = null, source: String? = null, content: @Composable () -> Unit) {
    // About 2:1 grouping: the title sits closer to its own row than to the shelf above.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Title, source, and "Tümünü gör" share the title's baseline.
        Row(Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(start = PageGutter, end = 6.dp)) {
            Row(Modifier.weight(1f).alignByBaseline()) {
                // "Popüler · Filmler": the catalog name anchors in white; the type after the dot is lighter and gray.
                Text(
                    title.split(" · ", limit = 2).let { parts ->
                        androidx.compose.ui.text.buildAnnotatedString {
                            withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(parts[0]) }
                            parts.getOrNull(1)?.let { type ->
                                withStyle(androidx.compose.ui.text.SpanStyle(color = TertiaryText)) { append(" · ") }
                                withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(type) }
                            }
                        }
                    },
                    style = ShelfTitleStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                )
                source?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp).alignByBaseline())
                }
            }
            // A compact text link keeps the row as tall as its title; the padding still gives a usable target.
            // The chevron's glyph carries about 5dp of side bearing, so the visible edge stays where the text ended.
            if (onSeeAll != null) Row(
                Modifier.alignByBaseline().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "$title tümünü gör", onClick = onSeeAll).padding(start = 10.dp, end = 5.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Tümünü Gör",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
    }
}

@Composable
private fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(color = color.copy(alpha = .14f), shape = RoundedCornerShape(100.dp), modifier = modifier) {
        Text(text, color = color, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun CatalogSkeleton() {
    Column(Modifier.padding(horizontal = PageGutter), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.width(180.dp).height(22.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(4) { Box(Modifier.width(112.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) }
        }
    }
}

