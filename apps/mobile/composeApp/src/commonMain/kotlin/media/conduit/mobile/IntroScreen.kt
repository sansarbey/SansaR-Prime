package media.conduit.mobile

import androidx.compose.runtime.Composable

/** Plays the bundled startup intro video before entering the app, skippable via remote or touch. */
@Composable
expect fun PlatformIntroOverlay(onFinished: () -> Unit)
