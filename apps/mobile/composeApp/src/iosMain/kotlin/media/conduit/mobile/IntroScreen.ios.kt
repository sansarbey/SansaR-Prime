package media.conduit.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

@Composable
actual fun PlatformIntroOverlay(onFinished: () -> Unit) {
    LaunchedEffect(Unit) { onFinished() }
}
