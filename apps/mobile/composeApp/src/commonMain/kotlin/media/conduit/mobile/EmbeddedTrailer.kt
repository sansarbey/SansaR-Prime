package media.conduit.mobile

import androidx.compose.runtime.Composable

@Composable
internal expect fun EmbeddedTrailerDialog(
    youtubeId: String,
    title: String,
    onDismiss: () -> Unit,
)
