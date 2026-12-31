package media.conduit.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import media.conduit.mobile.account.ProfileSnapshot
import media.conduit.mobile.downloads.isDownload
import kotlin.math.roundToInt

@Composable
internal fun PlayerStreamInfoDialog(
    request: PlaybackRequest,
    playback: PlaybackState,
    snapshot: ProfileSnapshot?,
    translucent: Boolean,
    onShowDetails: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val source = request.source
    val addon = snapshot?.addons?.firstOrNull { it.id == source?.addonId }
    val provider = (addon?.manifest?.get("name") as? JsonPrimitive)?.contentOrNull ?: addon?.manifestId
    val tech = playback.streamDetails
    val resolution = if (playback.videoWidth > 0 && playback.videoHeight > 0) {
        "${playback.videoWidth} × ${playback.videoHeight}"
    } else null
    val engine = when (playback.engine) {
        NativePlaybackEngine.Media3 -> "Media3"
        NativePlaybackEngine.Libmpv -> "mpv"
        NativePlaybackEngine.MPVKit -> "MPVKit"
    }
    val connection = when {
        request.isDownload -> "İndir"
        request.p2pRequestId != null -> "Eşler arası (P2P)"
        source?.kind == "url" -> "Doğrudan akış"
        else -> null
    }
    val fields = listOf(
        "Kaynak" to (provider ?: source?.name),
        "Aktarım" to connection,
        "Oynatıcı" to engine,
        "Video" to tech?.videoCodec,
        "Çözünürlük" to resolution,
        "Kare hızı" to tech?.frameRate?.takeIf { it.isFinite() && it > 0 }
            ?.let { "${(it * 1000).roundToInt() / 1000.0} fps" },
        "Ses" to tech?.audio,
        "Ses kodeği" to tech?.audioCodec,
        "Kanallar" to tech?.audioChannels?.takeIf { it > 0 }?.let {
            when (it) {
                1 -> "Mono"
                2 -> "Stereo"
                else -> "$it channels"
            }
        },
        "Altyazılar" to tech?.let { it.subtitle ?: "Kapalı" },
        "Video bit hızı" to tech?.videoBitrate?.takeIf { it >= 1000 }?.let { "${it / 1000} kb/s" },
        "Dosya" to source?.filename,
    ).filter { !it.second.isNullOrBlank() }

    val window = LocalWindowInfo.current.containerSize
    val sidePadding = if (window.width > window.height) 40.dp else 20.dp
    DialogFrame(
        label = "Oynatma Bilgisi",
        onDismiss = onDismiss,
        fullscreen = true,
        containerColor = if (translucent) MaterialTheme.colorScheme.background.copy(alpha = .45f) else OpaquePlayerPanelColor,
    ) {
        Column(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = sidePadding, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Oynatma Bilgisi",
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                onShowDetails?.let { TextButton(onClick = it) { Text("Tüm Detaylar") } }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Oynatma bilgisini kapat") }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 540.dp) 3 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        fields.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                repeat(columns) { index ->
                                    Column(Modifier.weight(1f)) {
                                        row.getOrNull(index)?.let { (label, value) ->
                                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(value.orEmpty(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun playbackTrackName(label: String?, language: String?): String? {
    val name = label?.takeIf(String::isNotBlank)
    val languageLabel = trackLanguageCode(language, label)?.let { languageName(it) ?: it }
    return when {
        name == null -> languageLabel
        languageLabel == null || name.contains(languageLabel, ignoreCase = true) -> name
        else -> "$name · $languageLabel"
    }
}
