package media.conduit.mobile

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import media.conduit.mobile.foundation.ResumeBehavior
import kotlin.math.roundToInt

@Composable
internal fun ResumeBehaviorDialog(selected: ResumeBehavior, onSelect: (ResumeBehavior) -> Unit, onDismiss: () -> Unit) {
    ConduitDialog("Kaldığı Yerden Devam", onDismiss, cancel = null) {
        ResumeBehavior.entries.forEach { behavior -> DialogChoice(behavior.label, behavior == selected) { onSelect(behavior) } }
    }
}

@Composable
internal fun ReadAheadDialog(seconds: Int?, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
    var automatic by remember { mutableStateOf(seconds == null) }
    var target by remember { mutableStateOf((seconds ?: 30).coerceIn(10, 120)) }
    ConduitDialog(
        "Ağ Ön Okuma",
        onDismiss,
        message = "Sonraki oynatmada geçerlidir. Bellek sınırları önbellek süresini azaltabilir.",
        confirm = DialogAction("Kaydet") { onSave(target.takeUnless { automatic }) },
    ) {
        DialogChoice("Otomatik", automatic) { automatic = true }
        DialogChoice("Özel", !automatic) { automatic = false }
        if (!automatic) {
            Text("$target seconds", Modifier.padding(start = 12.dp, top = 12.dp))
            Slider(value = target.toFloat(), onValueChange = { target = it.roundToInt() }, valueRange = 10f..120f, steps = 109)
        }
    }
}
