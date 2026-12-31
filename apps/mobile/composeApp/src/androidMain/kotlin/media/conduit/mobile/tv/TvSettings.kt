package media.conduit.mobile.tv

import media.conduit.mobile.requestFocusWhenReady
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import media.conduit.mobile.AndroidPlaybackEngine
import media.conduit.mobile.ExternalPlayerDescription
import media.conduit.mobile.PlatformBackHandler
import media.conduit.mobile.SubtitleStyleControls
import media.conduit.mobile.TMDB_NOTICE
import media.conduit.mobile.TmdbLogo
import media.conduit.mobile.TvShellModel
import media.conduit.mobile.account.AuthenticationMethods
import media.conduit.mobile.account.DiagnosticLevel
import media.conduit.mobile.account.DiagnosticLogEntry
import media.conduit.mobile.account.DiagnosticLogStore
import media.conduit.mobile.account.HomeRow
import media.conduit.mobile.account.InstalledAddonSummary
import media.conduit.mobile.account.AddonChoice
import media.conduit.mobile.account.addonProfiles
import media.conduit.mobile.account.addonSource
import media.conduit.mobile.account.arrangeHomeRows
import media.conduit.mobile.account.homeRowSettings
import media.conduit.mobile.account.withCollections
import media.conduit.mobile.account.newProfileAddonFields
import media.conduit.mobile.account.ProfileSummary
import media.conduit.mobile.AGE_LIMIT_DESCRIPTION
import media.conduit.mobile.AGE_LIMIT_UNAVAILABLE
import media.conduit.mobile.account.KIDS_DESCRIPTION
import media.conduit.mobile.account.canLimitRatings
import media.conduit.mobile.account.limitForKids
import media.conduit.mobile.account.ratingLimitFields
import media.conduit.mobile.ageLimitOptions
import media.conduit.mobile.account.LocalProfileLocks
import media.conduit.mobile.account.PIN_LENGTH
import media.conduit.mobile.account.needsParentalPin
import media.conduit.mobile.foundation.DevicePreferences
import media.conduit.mobile.foundation.ResumeBehavior
import media.conduit.mobile.foundation.AccentColor
import media.conduit.mobile.foundation.AppAction
import media.conduit.mobile.languagePreferenceLabel
import media.conduit.mobile.languagePreferenceOptions
import media.conduit.mobile.licenseNotices
import media.conduit.mobile.normalizeManifestUrl
import media.conduit.mobile.profileColor
import media.conduit.mobile.slideInOrder

/** How often the add-ons page looks for changes made on a phone. */
private const val AddonRefreshMs = 10_000L

private enum class TvSettingsSection(val label: String) {
    Profiles("Profiller"),
    Addons("Eklentiler"),
    HomeRows("Ana Sayfa Satırları"),
    Data("Profil Verileri"),
    Playback("Oynatma"),
    Appearance("Görünüm"),
    Account("Hesap"),
    Advanced("Gelişmiş"),
    About("Hakkında"),
}

/**
 * Settings on TV: a section list on the left that switches the pane on focus,
 * and that section's rows on the right.
 */
@Composable
internal fun TvSettings(model: TvShellModel, memory: TvFocusMemory, active: Boolean) {
    var section by remember { mutableStateOf(TvSettingsSection.Profiles) }
    var editing by remember { mutableStateOf<TvProfileDraft?>(null) }
    var logsOpen by remember { mutableStateOf(false) }
    PlatformBackHandler(enabled = active && (editing != null || logsOpen), onBack = { editing = null; logsOpen = false })
    // Closing the editor or the log viewer removes the focused control; hand focus back to the section list.
    val subpageOpen = editing != null || logsOpen
    var subpageUsed by remember { mutableStateOf(false) }
    LaunchedEffect(subpageOpen) {
        if (subpageOpen) subpageUsed = true
        else if (subpageUsed) {
            androidx.compose.runtime.withFrameNanos { }
            memory.restore()
        }
    }

    val pane = remember { FocusRequester() }
    val currentSection = remember { FocusRequester() }
    TvPage("Ayarlar") {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // Left and Right cross to the open section and to its first row, not to whatever is level with the
            // focused row: landing on another section would switch the pane.
            Column(
                Modifier.width(170.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown) pane.requestFocus()
                        true
                    }
                    .focusRestorer(currentSection)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TvSettingsSection.entries.forEach { entry ->
                    TvFocusable(
                        onClick = { section = entry },
                        onFocused = {
                            if (section != entry) {
                                section = entry
                                editing = null
                                logsOpen = false
                            }
                        },
                        container = { focused ->
                            when {
                                focused -> TvColors.ControlFocused
                                entry == section -> TvColors.Amber.copy(alpha = .15f)
                                else -> Color.Transparent
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                            .then(if (entry == section) Modifier.focusRequester(currentSection) else Modifier)
                            .tvRememberFocus(memory, "section:${entry.name}"),
                    ) {
                        Text(
                            entry.label,
                            color = if (entry == section) TvColors.AmberSoft else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }
            if (section == TvSettingsSection.Data) {
                TvProfileData(model, onBack = { section = TvSettingsSection.Profiles }, Modifier.weight(1f).fillMaxHeight().focusRequester(pane).focusGroup())
            } else LazyColumn(
                Modifier.weight(1f).fillMaxHeight().focusRequester(pane).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 60.dp),
            ) {
                when (section) {
                    TvSettingsSection.Profiles -> {
                        val draft = editing
                        if (draft != null) profileEditor(model, draft, onDone = { editing = null })
                        else profileList(model, onEdit = { editing = it })
                    }
                    TvSettingsSection.Data -> Unit
                    TvSettingsSection.Addons -> item { TvAddonManager(model) }
                    TvSettingsSection.HomeRows -> item { TvHomeRows(model) }
                    TvSettingsSection.Playback -> playbackSettings(model.preferences, model.onPreferencesChanged)
                    TvSettingsSection.Appearance -> appearanceSettings(model)
                    TvSettingsSection.Account -> item { TvAccountSettings(model) }
                    TvSettingsSection.Advanced -> advancedSettings(model, logsOpen, onLogs = { logsOpen = it })
                    TvSettingsSection.About -> aboutSettings(model)
                }
            }
        }
    }
}

@Composable
private fun TvProfileData(model: TvShellModel, onBack: () -> Unit, modifier: Modifier) {
    model.activeProfile?.let { profile ->
        media.conduit.mobile.ProfileTransferScreen(
            profile, requireNotNull(model.state.endpoint).baseUrl, model.account.session.token, model.api,
            onBack = onBack,
            onImported = { model.onProfilesChanged(profile.id); model.onRefresh() },
            modifier = modifier,
            webHandoff = {
                Text("Telefon veya tarayıcıda devam et", color = Color.White)
                var address by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(model.state.endpoint?.baseUrl) {
                    try {
                        address = model.api.profileTransferWebUrl(requireNotNull(model.state.endpoint).baseUrl)
                    } catch (cause: kotlinx.coroutines.CancellationException) { throw cause }
                    catch (_: Exception) { address = null }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    address?.let { url -> TvQrCode(url, Modifier.size(120.dp)) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        address?.let { Text(it, color = Color.White) }
                        Text("Sign in, select ${profile.name}, then open Settings > Your data on the web, or Profile data on mobile.", color = Color.White)
                        if (address == null) Text("Bu sunucuya bağlı web veya mobil uygulamayı kullanın.", color = Color.White)
                    }
                }
            },
        )
    }
}

@Composable
internal fun TvSettingRow(
    title: String,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    TvFocusable(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = when {
                        !enabled -> TvColors.Dim
                        destructive -> MaterialTheme.colorScheme.error
                        else -> Color.White
                    },
                    fontWeight = FontWeight.Medium,
                )
                detail?.let { Text(it, color = TvColors.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            value?.let { Text(it, color = TvColors.AmberSoft, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp)) }
        }
    }
}

@Composable
private fun TvSettingToggle(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    TvSettingRow(title, detail, onClick = { onChange(!checked) }, value = if (checked) "Açık" else "Kapalı")
}

/** A setting whose value is chosen from a short list in a dialog. */
@Composable
private fun TvSettingChoice(
    title: String,
    value: String,
    options: List<Pair<String, String>>,
    selectedKey: String,
    detail: String? = null,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    TvSettingRow(title, detail, onClick = { open = true }, value = value)
    if (open) {
        TvOptionDialog(title, options, selectedKey, onSelect = { open = false; onSelect(it) }, onDismiss = { open = false })
    }
}

private fun LazyListScope.sectionLabel(text: String) {
    item { TvSectionLabel(text, Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp)) }
}

@Composable
internal fun TvConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cancel = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(Unit) { cancel.requestFocusWhenReady() }
        Column(
            Modifier.width(420.dp).background(Color(0xFF18181B), RoundedCornerShape(16.dp))
                .border(1.dp, TvColors.Hairline, RoundedCornerShape(16.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(message, color = TvColors.Muted, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("İptal", onClick = onDismiss, modifier = Modifier.focusRequester(cancel))
                TvButton(confirmLabel, onClick = onConfirm, primary = true)
            }
        }
    }
}

// --- Profiles ---------------------------------------------------------------

/** The profile being created (null [id]) or edited. */
internal data class TvProfileDraft(val id: String?, val source: ProfileSummary?)

private val profileColors = listOf("#FFC107", "#FF8F00", "#E53935", "#8E24AA", "#3949AB", "#039BE5", "#00897B", "#43A047")

private fun LazyListScope.profileList(model: TvShellModel, onEdit: (TvProfileDraft) -> Unit) {
    sectionLabel("Profiller")
    items(model.profiles, key = ProfileSummary::id) { profile ->
        val activeProfile = profile.id == model.activeProfile?.id
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvFocusable(onClick = { model.dispatch(AppAction.SelectProfile(profile.id)) }, modifier = Modifier.weight(1f)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvAvatar(profile, 36.dp)
                    Column(Modifier.weight(1f)) {
                        TvProfileName(profile)
                        Text(
                            listOfNotNull(
                                if (profile.isKids) "Çocuk" else null,
                                addonSource(profile, model.account.bootstrap.addonProfiles(profile))?.let { "Uses ${it.name}'s add-ons" },
                            ).joinToString(" · ").ifBlank { "Profil" },
                            color = TvColors.Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (activeProfile) Text("Aktif", color = TvColors.AmberSoft, fontWeight = FontWeight.SemiBold)
                }
            }
            TvIconButton(Icons.Rounded.Edit, "Edit ${profile.name}", onClick = { onEdit(TvProfileDraft(profile.id, profile)) })
        }
    }
    item { TvButton("Profil Ekle", onClick = { onEdit(TvProfileDraft(null, null)) }, modifier = Modifier.padding(start = 12.dp, top = 8.dp)) }
}

private fun LazyListScope.profileEditor(model: TvShellModel, draft: TvProfileDraft, onDone: () -> Unit) {
    item(key = "editor:${draft.id}") {
        val profile = draft.source
        val scope = rememberCoroutineScope()
        var name by remember { mutableStateOf(profile?.name.orEmpty()) }
        var kids by remember { mutableStateOf(profile?.isKids ?: false) }
        var ageLimit by remember { mutableStateOf(profile?.ratingLimit) }
        var color by remember { mutableStateOf(profile?.avatarColor ?: profileColors.first()) }
        var url by remember { mutableStateOf(profile?.avatarUrl.orEmpty()) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val account = model.account
        val profiles = account.bootstrap.addonProfiles(profile)
        // The draft holds the profile as it was opened; a link or copy changes the one on the server.
        val target = profile?.let { opened -> profiles.firstOrNull { it.id == opened.id } ?: opened }
        var newAddons by remember { mutableStateOf<AddonChoice?>(null) }
        val locks = LocalProfileLocks.current
        var parentalPin by remember { mutableStateOf("") }
        val limitFields = ratingLimitFields(account.bootstrap, target, kids, ageLimit)
        val asksForPin = needsParentalPin(account.bootstrap, target, kids, limitFields.isNotEmpty())
        val first = remember { FocusRequester() }
        val saveFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocusWhenReady() }

        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvSectionLabel(if (profile == null) "Yeni Profil" else "Profili Düzenle", Modifier.padding(top = 12.dp))
            TvTextField(name, { name = it }, "Profil adı", Modifier.width(360.dp).focusRequester(first))
            TvSettingToggle("Çocuk profili", KIDS_DESCRIPTION, kids) { kids = it; ageLimit = limitForKids(it) }
            if (account.bootstrap.canLimitRatings()) {
                val limits = ageLimitOptions(kids)
                TvSettingChoice(
                    "Yaş sınırı", limits.firstOrNull { it.first == ageLimit }?.second.orEmpty(),
                    limits.map { (limit, label) -> limit.toString() to label }, ageLimit.toString(),
                    detail = AGE_LIMIT_DESCRIPTION,
                ) { ageLimit = it.toIntOrNull() }
            } else TvSettingRow("Yaş sınırı", AGE_LIMIT_UNAVAILABLE, onClick = {}, enabled = false)
            if (asksForPin) TvPinField(parentalPin, "Ebeveyn PIN'i", Modifier.width(360.dp)) { parentalPin = it }
            TvPinRows(model, target)
            TvAddonSourceRow(model, target, newAddons) { newAddons = it }
            TvSectionLabel("Avatar seç", Modifier.padding(top = 6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(media.conduit.mobile.BundledAvatars, key = { it.id }) { preset ->
                    val selected = url == preset.url
                    TvFocusable(
                        onClick = { url = preset.url },
                        shape = CircleShape,
                        container = { if (selected) TvColors.Amber else Color.White.copy(alpha = 0.08f) },
                        modifier = Modifier.size(54.dp),
                    ) {
                        AsyncImage(preset.url, preset.label, Modifier.matchParentSize().padding(2.dp), contentScale = ContentScale.Crop)
                    }
                }
            }
            TvSectionLabel("Avatar rengi", Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Keeps a custom color chosen on another device selectable here.
                (profileColors + color).distinctBy { it.uppercase() }.forEach { option ->
                    TvFocusable(onClick = { color = option; url = "" }, shape = CircleShape, container = { profileColor(option) }, modifier = Modifier.size(34.dp)) {
                        if (url.isBlank() && color.equals(option, ignoreCase = true)) {
                            Box(Modifier.align(Alignment.Center).size(12.dp).background(Color.White, CircleShape))
                        }
                    }
                }
            }
            TvTextField(
                url, { url = it }, "Avatar görsel bağlantısı (isteğe bağlı)",
                // Down from this wide field would otherwise land on Cancel, which sits nearer its center.
                Modifier.width(360.dp).focusProperties { down = saveFocus },
                placeholder = "https://example.com/avatar.png", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                TvButton(
                    if (saving) "Kaydediliyor…" else if (profile == null) "Profili Oluştur" else "Değişiklikleri Kaydet",
                    enabled = !saving,
                    primary = true,
                    modifier = Modifier.focusRequester(saveFocus),
                    onClick = {
                        scope.launch {
                            saving = true
                            error = null
                            runCatching {
                                val endpoint = requireNotNull(model.state.endpoint)
                                val cleanUrl = url.trim().ifBlank { null }
                                require(cleanUrl == null || cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://") || cleanUrl.startsWith("file:///android_asset/")) {
                                    "Avatar bağlantısı http://, https:// veya hazır avatar olmalıdır"
                                }
                                require(name.isNotBlank()) { "Bir profil adı girin" }
                                val pin = parentalPin.takeIf { asksForPin }
                                require(pin == null || pin.length == PIN_LENGTH) { "Ebeveyn PIN'ini girin" }
                                val cleanColor = color.takeIf { cleanUrl == null }
                                if (profile == null) {
                                    model.api.createProfile(
                                        endpoint.baseUrl, account.session.token, account.bootstrap.households.first().id,
                                        name, kids, newProfileAddonFields(newAddons, profiles), cleanColor, cleanUrl, pin, limitFields,
                                    )
                                } else {
                                    model.api.updateProfile(
                                        endpoint.baseUrl, account.session.token, profile.id,
                                        name, kids, cleanColor, cleanUrl, pin, limitFields,
                                    )
                                }
                            }.onSuccess { saved ->
                                if (asksForPin) locks?.markOpen(saved)
                                model.onProfilesChanged(saved.id)
                                onDone()
                            }.onFailure { error = it.message ?: "Profil kaydedilemedi" }
                            saving = false
                        }
                    },
                )
                TvButton("İptal", onClick = onDone)
            }
        }
    }
}

// --- Add-ons ----------------------------------------------------------------

@Composable
private fun TvAddonManager(model: TvShellModel) {
    val scope = rememberCoroutineScope()
    val profile = model.activeProfile
    val initial = model.sync.snapshot?.addons.orEmpty()
    var addons by remember(initial) { mutableStateOf(initial) }
    var manifestUrl by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var removeTarget by remember { mutableStateOf<InstalledAddonSummary?>(null) }
    val linked = profile?.let { addonSource(it, model.account.bootstrap.addonProfiles(it)) } != null

    fun runMutation(onSuccess: () -> Unit = {}, block: suspend (base: String, token: String, profileId: String) -> Unit) {
        val endpoint = model.state.endpoint ?: return
        val profileId = profile?.id ?: return
        scope.launch {
            busy = true
            error = null
            runCatching {
                block(endpoint.baseUrl, model.account.session.token, profileId)
                addons = model.api.synchronizeProfile(endpoint.baseUrl, model.account.session.token, profileId).addons
                model.onRefresh()
                onSuccess()
            }.onFailure { error = it.message ?: "Eklentiler güncellenemedi" }
            busy = false
        }
    }
    val install = {
        val url = normalizeManifestUrl(manifestUrl)
        if (!busy && url.isNotBlank()) {
            runMutation(onSuccess = { manifestUrl = "" }) { base, token, id -> model.api.installAddon(base, token, id, url) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        profile?.let { TvAddonSourceRow(model, it) }
        if (!linked) {
            TvAddonPhoneHandoff(model)
            TvSectionLabel("Hazır Eklentiler (Tek Tıkla Kur)", Modifier.padding(start = 14.dp, top = 12.dp))
            media.conduit.mobile.BundledPresetAddons.forEach { preset ->
                val alreadyInstalled = addons.any { it.manifestUrl == preset.manifestUrl }
                TvSettingRow(
                    title = preset.name,
                    detail = if (alreadyInstalled) "Kurulu — ${preset.description}" else preset.description,
                    enabled = !busy && !alreadyInstalled,
                    onClick = {
                        runMutation { base, token, id -> model.api.installAddon(base, token, id, preset.manifestUrl) }
                    },
                )
            }
            var communityItems by remember { mutableStateOf<List<media.conduit.mobile.account.CommunityAddonEntry>>(emptyList()) }
            var communityLoading by remember { mutableStateOf(false) }
            var communityError by remember { mutableStateOf<String?>(null) }
            var communityPage by remember { mutableStateOf(1) }
            var communityTotalPages by remember { mutableStateOf(1) }
            fun loadCommunity(page: Int) {
                scope.launch {
                    communityLoading = true
                    communityError = null
                    runCatching { model.api.fetchCommunityAddons(page) }
                        .onSuccess {
                            communityItems = it.items
                            communityPage = it.page
                            communityTotalPages = it.totalPages
                        }
                        .onFailure { communityError = it.message ?: "Eklentiler alınamadı" }
                    communityLoading = false
                }
            }
            LaunchedEffect(Unit) { loadCommunity(1) }
            TvSectionLabel("Topluluk Eklentileri (stremio-addons.net · Sayfa $communityPage / $communityTotalPages)", Modifier.padding(start = 14.dp, top = 12.dp))
            if (communityLoading) Text("stremio-addons.net üzerinden yükleniyor…", color = TvColors.Muted, modifier = Modifier.padding(horizontal = 14.dp))
            communityError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp)) }
            communityItems.forEach { entry ->
                val isInstalled = addons.any { addon ->
                    addon.manifestId.contains(entry.slug, ignoreCase = true) ||
                        addon.manifestUrl.contains(entry.slug, ignoreCase = true) ||
                        addon.manifest["name"]?.jsonPrimitive?.contentOrNull?.equals(entry.name, ignoreCase = true) == true
                }
                TvSettingRow(
                    title = entry.name,
                    detail = if (isInstalled) "Kurulu (${entry.slug})" else "stremio-addons.net üzerinden tek tıkla kur (${entry.slug})",
                    enabled = !busy && !isInstalled,
                    onClick = {
                        runMutation { base, token, id -> model.api.installCommunityAddon(base, token, id, entry.slug) }
                    },
                )
            }
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("Önceki Sayfa", enabled = !communityLoading && communityPage > 1, onClick = { communityPage -= 1; loadCommunity(communityPage) })
                TvButton("Sonraki Sayfa", enabled = !communityLoading, onClick = { communityPage += 1; loadCommunity(communityPage) })
            }
            TvSectionLabel("IPTV / M3U / Xtream Ekle", Modifier.padding(start = 14.dp, top = 12.dp))
            var tvIptvName by remember { mutableStateOf("Canlı TV Listem") }
            var tvIptvUrl by remember { mutableStateOf("") }
            var tvIptvUser by remember { mutableStateOf("") }
            var tvIptvPass by remember { mutableStateOf("") }
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvTextField(tvIptvName, { tvIptvName = it }, "Liste adı", Modifier.fillMaxWidth())
                TvTextField(tvIptvUrl, { tvIptvUrl = it }, "M3U veya Xtream Sunucu URL", Modifier.fillMaxWidth(), placeholder = "http://alan.com:8080")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvTextField(tvIptvUser, { tvIptvUser = it }, "Kullanıcı adı (Xtream)", Modifier.weight(1f))
                    TvTextField(tvIptvPass, { tvIptvPass = it }, "Şifre (Xtream)", Modifier.weight(1f))
                }
                TvButton(
                    if (busy) "Yükleniyor…" else "IPTV Listesini Ekle",
                    primary = true,
                    enabled = !busy && tvIptvUrl.trim().startsWith("http"),
                    onClick = {
                        val u = tvIptvUrl.trim(); val n = tvIptvName.trim(); val usr = tvIptvUser.trim(); val pwd = tvIptvPass.trim()
                        runMutation(onSuccess = { tvIptvUrl = ""; tvIptvUser = ""; tvIptvPass = "" }) { base, token, id ->
                            model.api.installIptvSource(base, token, id, n, u, usr, pwd)
                        }
                    },
                )
            }
            TvSectionLabel("URL ile Eklenti Kur", Modifier.padding(start = 14.dp, top = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvTextField(
                    manifestUrl, { manifestUrl = it }, "Manifest bağlantısı", Modifier.weight(1f),
                    placeholder = "https://…/manifest.json", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, onImeAction = install,
                )
                TvButton(if (busy) "Kuruluyor…" else "Kur", onClick = install, primary = true, enabled = !busy && normalizeManifestUrl(manifestUrl).isNotBlank())
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp)) }
        TvSectionLabel("Yüklü Eklentiler · ${addons.count { it.enabled }} / ${addons.size} aktif", Modifier.padding(start = 14.dp, top = 12.dp))
        if (addons.isEmpty()) Text("Henüz yüklü eklenti yok.", color = TvColors.Muted, modifier = Modifier.padding(14.dp))
        addons.forEachIndexed { index, addon ->
            val name = addon.manifest["name"]?.jsonPrimitive?.contentOrNull ?: addon.manifestId
            val logo = addon.manifest["logo"]?.jsonPrimitive?.contentOrNull
            val version = addon.manifest["version"]?.jsonPrimitive?.contentOrNull
            val catalogs = addon.manifest["catalogs"]?.let { runCatching { it.jsonArray.size }.getOrDefault(0) } ?: 0
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TvFocusable(
                    onClick = { runMutation { base, token, id -> model.api.setAddonEnabled(base, token, id, addon.id, !addon.enabled) } },
                    enabled = !linked && !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(36.dp).background(Color.White.copy(alpha = .05f), RoundedCornerShape(8.dp))) {
                            if (!logo.isNullOrBlank()) AsyncImage(logo, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
                            else Icon(Icons.Rounded.Extension, null, tint = TvColors.Amber, modifier = Modifier.align(Alignment.Center).size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(version?.let { "v$it" }, "$catalogs catalogs").joinToString(" · "),
                                color = TvColors.Muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(if (addon.enabled) "Açık" else "Kapalı", color = if (addon.enabled) TvColors.AmberSoft else TvColors.Dim, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (!linked) {
                    if (index > 0) TvIconButton(Icons.Rounded.ArrowUpward, "Move $name up", size = 38.dp, onClick = {
                        if (!busy) runMutation { base, token, id -> model.api.moveAddon(base, token, id, addon.id, index - 1) }
                    })
                    if (index < addons.lastIndex) TvIconButton(Icons.Rounded.ArrowDownward, "Move $name down", size = 38.dp, onClick = {
                        if (!busy) runMutation { base, token, id -> model.api.moveAddon(base, token, id, addon.id, index + 1) }
                    })
                    TvIconButton(Icons.Rounded.Refresh, "Refresh $name", size = 38.dp, onClick = {
                        if (!busy) runMutation { base, token, id -> model.api.installAddon(base, token, id, addon.manifestUrl) }
                    })
                    TvIconButton(Icons.Rounded.DeleteOutline, "Remove $name", size = 38.dp, onClick = { removeTarget = addon })
                }
            }
        }
    }
    removeTarget?.let { target ->
        val name = target.manifest["name"]?.jsonPrimitive?.contentOrNull ?: target.manifestId
        TvConfirmDialog(
            title = "Eklenti kaldırılsın mı?",
            message = "$name will stop providing catalogs and streams for this profile.",
            confirmLabel = "Kaldır",
            onConfirm = {
                removeTarget = null
                runMutation { base, token, id -> model.api.removeAddon(base, token, id, target.id) }
            },
            onDismiss = { removeTarget = null },
        )
    }
}

/** Add-on links are long, so the web app on a phone is the easier place to paste one. New add-ons appear here on their own. */
@Composable
private fun TvAddonPhoneHandoff(model: TvShellModel) {
    val baseUrl = model.state.endpoint?.baseUrl ?: return
    var address by remember(baseUrl) { mutableStateOf<String?>(null) }
    LaunchedEffect(baseUrl) {
        address = try {
            model.api.profileTransferWebUrl(baseUrl)
        } catch (cause: kotlinx.coroutines.CancellationException) {
            throw cause
        } catch (_: Exception) {
            null
        }
        while (address != null) {
            delay(AddonRefreshMs)
            model.onRefresh()
        }
    }
    val url = address ?: return
    TvSectionLabel("Telefonunuzdan ekleyin", Modifier.padding(start = 14.dp, top = 12.dp))
    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        TvQrCode(url, Modifier.size(104.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Telefonunuzda açmak için tarayın", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "Sign in, choose ${model.activeProfile?.name ?: "this profile"}, ardından Ayarlar > Eklentiler'i açın. Yeni eklentiler burada görünecektir.",
                color = TvColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

// --- Home rows ----------------------------------------------------------------

/** Orders, renames, and hides the profile's home rows. Changes apply when saved. */
@Composable
private fun TvHomeRows(model: TvShellModel) {
    val scope = rememberCoroutineScope()
    val profile = model.activeProfile
    val installed = model.sync.snapshot?.addons
    val addons = remember(installed, profile?.collections) { installed.orEmpty().withCollections(profile?.collections) }
    val saved = profile?.homeRows.orEmpty()
    val savedRows = remember(addons, saved) { arrangeHomeRows(addons, saved) }
    var rows by remember(profile?.id, addons) { mutableStateOf(savedRows) }
    var renaming by remember { mutableStateOf<HomeRow?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val dirty = homeRowSettings(rows, saved) != homeRowSettings(savedRows, saved)
    val shown = rows.count { it.enabled }
    // Arrows stay in place at the ends so focus never lands on a removed button.
    fun move(index: Int, offset: Int) {
        if (index + offset !in rows.indices) return
        rows = rows.toMutableList().apply { add(index + offset, removeAt(index)) }
    }
    fun save() {
        val endpoint = model.state.endpoint ?: return
        val profileId = profile?.id ?: return
        scope.launch {
            saving = true
            error = null
            runCatching { model.api.updateHomeRows(endpoint.baseUrl, model.account.session.token, profileId, homeRowSettings(rows, saved)) }
                .onSuccess { model.onProfilesChanged(null) }
                .onFailure { error = it.message ?: "Ana sayfa satırları kaydedilemedi" }
            saving = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvSectionLabel("Home rows · $shown of ${rows.size} shown", Modifier.padding(start = 14.dp, top = 12.dp))
        // Disabled buttons drop focus to the section list, which switches sections and discards edits.
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvButton(if (saving) "Kaydediliyor…" else if (dirty) "Kaydet" else "Kaydedildi", onClick = { if (dirty && !saving) save() }, primary = dirty)
            TvButton("Tümünü göster", onClick = { rows = rows.map { it.copy(enabled = true) } })
            TvButton("Tümünü gizle", onClick = { rows = rows.map { it.copy(enabled = false) } })
            TvButton("Sıfırla", onClick = { rows = arrangeHomeRows(addons) })
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp)) }
        if (rows.isEmpty()) Text("Etkin eklentilerden hiçbiri ana sayfa kataloğu sunmuyor.", color = TvColors.Muted, modifier = Modifier.padding(14.dp))
        LookaheadScope { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { rows.forEachIndexed { index, row ->
            // Keyed so focus follows a row when it moves.
            key(row.key) {
                Row(Modifier.slideInOrder(this@LookaheadScope), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvFocusable(
                        onClick = { rows = rows.map { if (it.key == row.key) it.copy(enabled = !it.enabled) else it } },
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.title, color = if (row.enabled) Color.White else TvColors.Dim, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (row.title == row.defaultTitle) row.addonName else "${row.addonName} · ${row.defaultTitle}",
                                    color = TvColors.Muted,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(if (row.enabled) "Açık" else "Kapalı", color = if (row.enabled) TvColors.AmberSoft else TvColors.Dim, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    TvIconButton(Icons.Rounded.ArrowUpward, "Move ${row.title} up", size = 38.dp, onClick = { move(index, -1) })
                    TvIconButton(Icons.Rounded.ArrowDownward, "Move ${row.title} down", size = 38.dp, onClick = { move(index, 1) })
                    TvIconButton(Icons.Rounded.Edit, "Rename ${row.title}", size = 38.dp, onClick = { renaming = row })
                }
            }
        } } }
    }
    renaming?.let { target ->
        TvRenameDialog(
            target,
            onDone = { title ->
                rows = rows.map { if (it.key == target.key) it.copy(title = title.trim().ifEmpty { target.defaultTitle }) else it }
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
}

@Composable
private fun TvRenameDialog(row: HomeRow, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var title by remember(row.key) { mutableStateOf(row.title) }
    val field = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(Unit) { field.requestFocusWhenReady() }
        Column(
            Modifier.width(460.dp).background(Color(0xFF18181B), RoundedCornerShape(16.dp))
                .border(1.dp, TvColors.Hairline, RoundedCornerShape(16.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Rename row", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            TvTextField(
                title, { title = it.take(120) }, "Satır başlığı", Modifier.fillMaxWidth().focusRequester(field),
                placeholder = row.defaultTitle, imeAction = ImeAction.Done, onImeAction = { onDone(title) },
            )
            Text("Leave empty to use ${row.defaultTitle}.", color = TvColors.Muted, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("İptal", onClick = onDismiss)
                TvButton("Tamam", onClick = { onDone(title) }, primary = true)
            }
        }
    }
}

// --- Playback and appearance --------------------------------------------------

internal fun LazyListScope.playbackSettings(preferences: DevicePreferences, update: (DevicePreferences) -> Unit) {
    sectionLabel("Oynatıcı")
    item { TvSettingToggle("Use external player", ExternalPlayerDescription, preferences.externalPlayer) { update(preferences.copy(externalPlayer = it)) } }
    item {
        TvSettingChoice(
            "Oynatıcı Motoru",
            preferences.androidPlaybackEngine.label,
            AndroidPlaybackEngine.entries.map { it.name to "${it.label} · ${it.description}" },
            preferences.androidPlaybackEngine.name,
        ) { key -> AndroidPlaybackEngine.entries.firstOrNull { it.name == key }?.let { update(preferences.copy(androidPlaybackEngine = it)) } }
    }
    item {
        TvSettingChoice("Kaldığı Yerden Devam", preferences.resumeBehavior.label, ResumeBehavior.entries.map { it.name to it.label }, preferences.resumeBehavior.name) { key ->
            ResumeBehavior.entries.firstOrNull { it.name == key }?.let { update(preferences.copy(resumeBehavior = it)) }
        }
    }
    item { TvSettingToggle("Kayıtlı kaynakları otomatik seç", "Mevcut olduğunda son seçilen kaynağı tekrar kullan", preferences.autoSelectSavedStreams) { update(preferences.copy(autoSelectSavedStreams = it)) } }
    item { TvSettingToggle("Kaynakları otomatik seç", "Sonraki ve sıradaki oynatma için kaynakları otomatik seç", preferences.autoSelectNextStreams) { update(preferences.copy(autoSelectNextStreams = it)) } }
    item { TvSettingToggle("İntro ve jeneriği atla", "Zaman damgaları mevcut olduğunda atlama düğmelerini göster", preferences.skipSegments) { update(preferences.copy(skipSegments = it)) } }
    item { TvSettingToggle("Oynatmayı otomatik devam ettir", "Oynatma bittiğinde sıradaki öğeyi veya bölümü başlat", preferences.autoplayNextEpisode) { update(preferences.copy(autoplayNextEpisode = it)) } }
    item { TvSettingToggle("Hala izleyip izlemediğimi sor", "Etkileşim olmadan arka arkaya üç bölümden sonra durdur", preferences.askIfStillWatching) { update(preferences.copy(askIfStillWatching = it)) } }
    sectionLabel("Oynatma ince ayarı")
    item {
        val durations = ((10..120 step 10).toList() + listOfNotNull(preferences.readAheadSeconds)).distinct().sorted()
        val options = listOf("automatic" to "Otomatik") + durations.map { it.toString() to "$it seconds" }
        TvSettingChoice("Ağ Ön Okuma", preferences.readAheadSeconds?.let { "$it seconds" } ?: "Otomatik", options, preferences.readAheadSeconds?.toString() ?: "automatic") { key ->
            update(preferences.copy(readAheadSeconds = key.toIntOrNull()))
        }
    }
    if (preferences.androidPlaybackEngine != AndroidPlaybackEngine.Media3) {
        item {
            TvSettingToggle("Donanım kod çözme", "Otomatik yedekleme dahil libmpv için geçerlidir. Sonraki oynatmada uygulanır.", preferences.hardwareDecoding) {
                update(preferences.copy(hardwareDecoding = it))
            }
        }
    }
    sectionLabel("Ses ve altyazılar")
    item {
        TvSettingChoice("Tercih edilen ses dili", languagePreferenceLabel(preferences.preferredAudioLanguage), languagePreferenceOptions, preferences.preferredAudioLanguage) {
            update(preferences.copy(preferredAudioLanguage = it))
        }
    }
    item {
        TvSettingChoice("Birincil Altyazı Dili", languagePreferenceLabel(preferences.preferredSubtitleLanguage), languagePreferenceOptions, preferences.preferredSubtitleLanguage) {
            update(preferences.copy(preferredSubtitleLanguage = it))
        }
    }
    item {
        TvSettingChoice("İkinci altyazı dili", preferences.secondarySubtitleLanguage?.let(::languagePreferenceLabel) ?: "Yok", listOf("Yok" to "Yok") + languagePreferenceOptions, preferences.secondarySubtitleLanguage ?: "Yok") {
            update(preferences.copy(secondarySubtitleLanguage = it.takeUnless { language -> language == "Yok" }))
        }
    }
    item { TvSettingToggle("Yalnızca zorunlu altyazılar", "Yalnızca farklı dildeki diyaloglar için altyazı göster", preferences.forcedSubtitlesOnly) { update(preferences.copy(forcedSubtitlesOnly = it)) } }
    item {
        SubtitleStyleControls(
            style = preferences.subtitleStyle,
            onChange = { update(preferences.copy(subtitleStyle = it)) },
            modifier = Modifier.width(360.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            contentColor = Color.White,
        )
    }
}

private fun LazyListScope.appearanceSettings(model: TvShellModel) {
    val preferences = model.preferences
    sectionLabel("Tema ve Açılış")
    item { TvSettingToggle("AMOLED siyah", "Saf siyah arka plan kullan", preferences.amoledBlack) { model.onPreferencesChanged(preferences.copy(amoledBlack = it)) } }
    item {
        TvSettingChoice("Vurgu rengi", preferences.accentColor.label, AccentColor.entries.map { it.name to it.label }, preferences.accentColor.name) {
            model.onPreferencesChanged(preferences.copy(accentColor = AccentColor.valueOf(it)))
        }
    }
    item { TvSettingToggle("Afişlerde Puanlar", "Katalogda varsa IMDb puanını göster", preferences.posterRatings) { model.onPreferencesChanged(preferences.copy(posterRatings = it)) } }
    if (tvPlaysTrailers) item { TvSettingToggle("Ana Sayfada Fragmanlar", "Bir içeriğin üzerinde durduğunuzda sessiz fragman oynat", preferences.trailers) { model.onPreferencesChanged(preferences.copy(trailers = it)) } }
    item {
        TvSettingChoice(
            "Türkçe Oynatma Tercihi",
            preferences.turkishPlaybackMode.label,
            media.conduit.mobile.foundation.TurkishPlaybackMode.entries.map { it.name to it.label },
            preferences.turkishPlaybackMode.name,
            detail = preferences.turkishPlaybackMode.detail,
        ) {
            model.onPreferencesChanged(preferences.copy(turkishPlaybackMode = media.conduit.mobile.foundation.TurkishPlaybackMode.valueOf(it)))
        }
    }
    item {
        TvSettingChoice(
            "Uygulama dili",
            preferences.appLanguage.label,
            media.conduit.mobile.foundation.AppLanguage.entries.map { it.name to it.label },
            preferences.appLanguage.name,
        ) {
            model.onPreferencesChanged(preferences.copy(appLanguage = media.conduit.mobile.foundation.AppLanguage.valueOf(it)))
        }
    }
    item { TvSettingToggle("Açılış İntrosu", "Uygulama açılışında SansaR Prime introsunu oynat", preferences.showIntro) { model.onPreferencesChanged(preferences.copy(showIntro = it)) } }
    item { TvSettingToggle("Animasyonları azalt", "Daha sade geçişler ve hareketler kullan", preferences.reduceAnimations) { model.onPreferencesChanged(preferences.copy(reduceAnimations = it)) } }
}

// --- Account ------------------------------------------------------------------

@Composable
private fun TvAccountSettings(model: TvShellModel) {
    val scope = rememberCoroutineScope()
    val baseUrl = model.state.endpoint?.baseUrl.orEmpty()
    val token = model.account.session.token
    var methods by remember { mutableStateOf<AuthenticationMethods?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var changingPassword by remember { mutableStateOf(false) }
    var recoveryCodes by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmSignOut by remember { mutableStateOf(false) }
    LaunchedEffect(token) {
        methods = runCatching { model.api.authenticationMethods(baseUrl, token) }.getOrElse { message = it.message; null }
    }
    val passwordEnabled = methods?.passwordEnabled == true

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TvSectionLabel("Status", Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            Text(model.account.bootstrap.user?.email ?: "SansaR Prime hesabı", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(baseUrl, color = TvColors.Muted, style = MaterialTheme.typography.bodySmall)
        }
        TvSectionLabel("Security", Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
        TvSettingRow(
            if (passwordEnabled) "Şifreyi Değiştir" else "Şifreyi Etkinleştir",
            if (methods == null) "Kimlik doğrulama yöntemleri yükleniyor…" else "Giriş yapmak için e-posta ve şifre kullan",
            onClick = { changingPassword = true },
            enabled = methods != null,
        )
        if (passwordEnabled) {
            TvSettingRow(
                "Şifreyi devre dışı bırak",
                if (methods?.linkedProviders?.isNotEmpty() == true) "Continue signing in with ${methods?.configuredProviderName ?: "your linked provider"}" else "Link another provider before disabling",
                destructive = true,
                onClick = {
                    scope.launch {
                        runCatching { model.api.setPasswordMode(baseUrl, token, false) }
                            .onSuccess { methods = methods?.copy(passwordEnabled = it); message = "Şifre devre dışı" }
                            .onFailure { message = it.message }
                    }
                },
            )
        }
        TvSettingRow("Yeni kurtarma kodları oluştur", "Eski kullanılmamış kodlar artık çalışmayacak", onClick = {
            scope.launch {
                runCatching { model.api.generateRecoveryCodes(baseUrl, token) }
                    .onSuccess { recoveryCodes = it }
                    .onFailure { message = it.message }
            }
        })
        message?.let { Text(it, color = TvColors.Warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp)) }
        TvSectionLabel("Session", Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
        TvSettingRow("Çıkış Yap", "Bu hesabı ve önbelleğe alınmış verilerini bu TV'den kaldırır", destructive = true, onClick = { confirmSignOut = true })
    }

    if (confirmSignOut) {
        TvConfirmDialog("Çıkış yapılsın mı?", "Bu TV'de tekrar giriş yapmanız gerekecek.", "Çıkış Yap", onConfirm = { confirmSignOut = false; model.onSignOut() }, onDismiss = { confirmSignOut = false })
    }
    if (changingPassword) {
        var current by remember { mutableStateOf("") }
        var next by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val first = remember { FocusRequester() }
        Dialog(onDismissRequest = { changingPassword = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            LaunchedEffect(Unit) { first.requestFocusWhenReady() }
            Column(
                Modifier.width(420.dp).background(Color(0xFF18181B), RoundedCornerShape(16.dp))
                    .border(1.dp, TvColors.Hairline, RoundedCornerShape(16.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(if (passwordEnabled) "Şifreyi Değiştir" else "Şifreyi Etkinleştir", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (passwordEnabled) {
                    TvTextField(current, { current = it }, "Mevcut şifre", Modifier.fillMaxWidth().focusRequester(first), password = true, keyboardType = KeyboardType.Password)
                }
                TvTextField(
                    next, { next = it }, "Yeni Şifre",
                    Modifier.fillMaxWidth().then(if (passwordEnabled) Modifier else Modifier.focusRequester(first)),
                    placeholder = "En az 8 karakter", password = true, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton("İptal", onClick = { changingPassword = false })
                    TvButton("Kaydet", primary = true, enabled = next.length >= 8, onClick = {
                        scope.launch {
                            runCatching { model.api.setPasswordMode(baseUrl, token, true, next, current.takeIf { passwordEnabled }) }
                                .onSuccess { methods = methods?.copy(passwordEnabled = it); message = "Şifre kaydedildi"; changingPassword = false }
                                .onFailure { error = it.message ?: "Şifre kaydedilemedi" }
                        }
                    })
                }
            }
        }
    }
    if (recoveryCodes.isNotEmpty()) {
        val saved = remember { FocusRequester() }
        Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            LaunchedEffect(Unit) { saved.requestFocusWhenReady() }
            Column(
                Modifier.width(460.dp).background(Color(0xFF18181B), RoundedCornerShape(16.dp))
                    .border(1.dp, TvColors.Hairline, RoundedCornerShape(16.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Kurtarma kodlarınızı kaydedin", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Her kod tek kullanımlıktır. Not alın veya fotoğrafını çekin.", color = TvColors.Muted, style = MaterialTheme.typography.bodyMedium)
                recoveryCodes.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        pair.forEach { Text(it, color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)) }
                    }
                }
                TvButton("I saved them", primary = true, onClick = { recoveryCodes = emptyList() }, modifier = Modifier.padding(top = 6.dp).focusRequester(saved))
            }
        }
    }
}

// --- Advanced and about -------------------------------------------------------

private fun LazyListScope.advancedSettings(model: TvShellModel, logsOpen: Boolean, onLogs: (Boolean) -> Unit) {
    val preferences = model.preferences
    if (logsOpen) {
        item { TvDebugLogs(model, onClose = { onLogs(false) }) }
        return
    }
    sectionLabel("Başlangıç")
    item { TvSettingToggle("Son profili hatırla", "Bu cihazda kullanılan profile otomatik dön", preferences.rememberLastProfile) { model.onPreferencesChanged(preferences.copy(rememberLastProfile = it)) } }
    sectionLabel("Diagnostics")
    item { TvSettingToggle("Hata ayıklama günlüğü", "Collect additional local diagnostic information", preferences.debugLogging) { model.onPreferencesChanged(preferences.copy(debugLogging = it)) } }
    item { TvSettingRow("View debug logs", "Oynatma, yayın ve uygulama tanılaması", onClick = { onLogs(true) }) }
}

@Composable
private fun TvDebugLogs(model: TvShellModel, onClose: () -> Unit) {
    val entries by DiagnosticLogStore.entries.collectAsState()
    var category by remember { mutableStateOf("Tümü") }
    var level by remember { mutableStateOf<DiagnosticLevel?>(null) }
    val categories = remember(entries) { listOf("Tümü") + entries.asSequence().map(DiagnosticLogEntry::categoryGroup).distinct().sorted() }
    val filtered = remember(entries, category, level) {
        entries.filter { (category == "Tümü" || it.categoryGroup == category) && (level == null || it.level == level) }
    }
    val visible = remember(filtered) { filtered.takeLast(80) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusWhenReady() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("Geri", onClick = onClose, modifier = Modifier.focusRequester(first))
            TvButton("Share", onClick = { model.shareText(DiagnosticLogStore.copyText(filtered)) })
            TvButton("Temizle", onClick = { DiagnosticLogStore.clear() })
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(categories) { name -> TvChip(name, selected = category == name, onClick = { category = name }) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { TvChip("Tüm düzeyler", selected = level == null, onClick = { level = null }) }
            items(DiagnosticLevel.entries) { entry -> TvChip(entry.label, selected = level == entry, onClick = { level = entry }) }
        }
        Text(
            "Latest ${visible.size} of ${filtered.size} filtered · ${entries.size}/${DiagnosticLogStore.maxEntries} retained · UTC",
            color = TvColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )
        // Each line is focusable so the D-pad can scroll through the log.
        visible.forEach { entry ->
            TvFocusable(onClick = {}, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(6.dp)) {
                Text(
                    entry.formatted,
                    color = when (entry.level) {
                        DiagnosticLevel.Error -> MaterialTheme.colorScheme.error
                        DiagnosticLevel.Warn -> Color(0xFFFFC857)
                        else -> Color(0xFFE4E4E7)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

private fun LazyListScope.aboutSettings(model: TvShellModel) {
    val platform = model.platform
    sectionLabel("Bu cihaz")
    item {
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Android TV için SansaR Prime", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("${platform.name} ${platform.version} · ${platform.device}", color = TvColors.Muted, style = MaterialTheme.typography.bodySmall)
            Text(model.state.endpoint?.baseUrl.orEmpty(), color = TvColors.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    sectionLabel("Privacy")
    item { TvAboutLine("SansaR Prime hesap, profil, kitaplık ve izleme verilerini seçtiğiniz cihazda veya sunucuda saklar.") }
    item { TvAboutLine("github.com/conduit-media/conduit#data-and-privacy-model") }
    sectionLabel("Açık kaynak")
    item { TvAboutLine("Katkıda bulunanlar proje deposunda belirtilmiştir.") }
    items(licenseNotices(platform.name)) { notice -> TvAboutLine(notice.removePrefix("https://")) }
    if (model.account.bootstrap.tmdbEnabled) {
        sectionLabel("Film ve Dizi verileri")
        item { Box(Modifier.padding(horizontal = 14.dp)) { TmdbLogo() } }
        item { TvAboutLine(TMDB_NOTICE) }
    }
}

/** Focusable so the D-pad can scroll the About text. */
@Composable
private fun TvAboutLine(text: String) {
    TvFocusable(onClick = {}, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(6.dp)) {
        Text(text, color = Color(0xFFD4D4D8), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp))
    }
}
