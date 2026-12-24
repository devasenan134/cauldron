package io.github.devasenan134.cauldron.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    var message by remember { mutableStateOf("") }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            when (result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.lowercase()?.trim()) {
                "next", "next step" -> index = (index + 1).coerceAtMost(steps.lastIndex)
                "previous", "previous step" -> index = (index - 1).coerceAtLeast(0)
                else -> message = "Say next step or previous step."
            }
        }
    }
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
                OutlinedButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Say next step or previous step")
                    }
                    runCatching { voice.launch(intent) }.onFailure { message = "Speech recognition is unavailable." }
                }, modifier = Modifier.fillMaxWidth()) { Text("Voice command") }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close cooking mode") }
            }
        }
    }
}
