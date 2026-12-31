package media.conduit.mobile

import androidx.compose.runtime.Composable

internal const val ExternalPlayerDescription = "Doğrudan kaynakları VLC, mpv veya başka bir uygulamada açın. P2P kaynakları uygulama içinde kalır."

/** A resolved direct stream handed to another installed player. */
internal data class ExternalPlayerRequest(
    val url: String,
    val title: String,
    val requestHeaders: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val chooseApp: Boolean = false,
)

/**
 * Returns a launcher on platforms that can open streams in other apps, or null
 * where that is unavailable. The launcher returns false when no app can play the stream.
 */
@Composable
internal expect fun rememberExternalPlayerLauncher(allowVlc: Boolean = false): ((ExternalPlayerRequest) -> Boolean)?
