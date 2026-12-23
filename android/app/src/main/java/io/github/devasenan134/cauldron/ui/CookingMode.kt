package io.github.devasenan134.cauldron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.devasenan134.cauldron.data.Step

@Composable
fun CookingMode(title: String, steps: List<Step>, onClose: () -> Unit) {
    if (steps.isEmpty()) return
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = steps[index.coerceIn(steps.indices)]
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text("Step ${index + 1} of ${steps.size}", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(24.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(step.title.ifBlank { "Cooking step" }, style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(16.dp))
                    Text(step.text, style = MaterialTheme.typography.headlineSmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { index-- }, enabled = index > 0, modifier = Modifier.weight(1f).height(56.dp)) {
                        Text("Previous")
                    }
                    Button(onClick = { if (index == steps.lastIndex) onClose() else index++ },
                        modifier = Modifier.weight(1f).height(56.dp)) {
                        Text(if (index == steps.lastIndex) "Finish" else "Next step")
                    }
                }
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close cooking mode") }
            }
        }
    }
}
