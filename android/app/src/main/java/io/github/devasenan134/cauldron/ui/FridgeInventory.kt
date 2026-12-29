package io.github.devasenan134.cauldron.ui

import android.app.Activity
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.devasenan134.cauldron.data.InventoryItem
import io.github.devasenan134.cauldron.data.InventorySuggestion
import io.github.devasenan134.cauldron.data.KitchenReminders
import kotlinx.coroutines.launch

@Composable
fun FridgeInventory(openRecipe: (Int) -> Unit) {
    val app = app()
    val context = LocalContext.current
    var reminders by remember { mutableStateOf(KitchenReminders.enabled(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { KitchenReminders.setEnabled(context, true); reminders = true }
    }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(emptyList<InventoryItem>()) }
    var suggestions by remember { mutableStateOf(emptyList<InventorySuggestion>()) }
    var revision by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<InventoryItem?>(null) }
    var name by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("1") }
    var unit by remember { mutableStateOf("") }
    var reorder by remember { mutableStateOf("0") }
    var stocked by remember { mutableStateOf(today()) }
    var expiry by remember { mutableStateOf("") }
    var form by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { name = it }
        }
    }
    val synced = app.sync.areas.collectAsState().value["inventory"]
    LaunchedEffect(revision, synced) {
        runCatching { app.api.inventory() }.onSuccess { items = it }.onFailure { message = "Could not load inventory." }
        runCatching { app.api.inventorySuggestions() }.onSuccess { suggestions = it }
    }
    fun edit(item: InventoryItem?) {
        editing = item
        name = item?.name ?: ""
        quantity = item?.quantity?.toString() ?: "1"
        unit = item?.unit ?: ""
        reorder = item?.reorderAt?.toString() ?: "0"
        stocked = item?.stockedOn ?: today()
        expiry = item?.expiresOn ?: ""
        form = true
        message = ""
    }
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Fridge inventory", style = MaterialTheme.typography.titleLarge)
        OutlinedButton(onClick = {
            if (reminders) {
                KitchenReminders.setEnabled(context, false)
                reminders = false
            } else if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                KitchenReminders.setEnabled(context, true)
                reminders = true
            }
        }) { Text(if (reminders) "Turn off kitchen reminders" else "Enable kitchen reminders") }
        items.sortedBy { it.expiresOn ?: "9999" }.forEach { item ->
            Text("${item.name} · ${item.quantity} ${item.unit}", style = MaterialTheme.typography.titleMedium)
            if (item.quantity <= item.reorderAt) Text("Running low")
            item.expiresOn?.let { Text("Recorded expiry: $it") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { edit(item) }) { Text("Edit") }
                if (item.quantity <= item.reorderAt) OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { app.api.addGrocery(item.name, "") }.onSuccess { message = "Added to groceries." }
                            .onFailure { message = "Could not add to groceries." }
                    }
                }) { Text("Add to grocery") }
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { app.api.deleteInventory(item.id) }.onSuccess { revision++ }
                            .onFailure { message = "Could not remove item." }
                    }
                }) { Text("Remove") }
            }
        }
        if (suggestions.isNotEmpty()) {
            Text("Use soon in recipes", style = MaterialTheme.typography.titleMedium)
            suggestions.take(8).forEach { recipe ->
                OutlinedButton(onClick = { openRecipe(recipe.id) }) { Text("${recipe.title} · ${recipe.ingredients.joinToString()}") }
            }
        }
        if (!form) Button(onClick = { edit(null) }) { Text("Add inventory item") }
        if (form) {
            OutlinedTextField(name, { name = it }, label = { Text("Ingredient name") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                }
                runCatching { voice.launch(intent) }.onFailure { message = "Speech recognition is unavailable." }
            }) { Text("Speak ingredient name") }
            Text("Your device speech provider may process your voice.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(quantity, { quantity = it }, label = { Text("Quantity") })
            OutlinedTextField(unit, { unit = it }, label = { Text("Unit") })
            OutlinedTextField(reorder, { reorder = it }, label = { Text("Reorder at") })
            OutlinedTextField(stocked, { stocked = it }, label = { Text("Stocked on (YYYY-MM-DD)") })
            OutlinedTextField(expiry, { expiry = it }, label = { Text("Expiry (YYYY-MM-DD, optional)") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val q = quantity.toDoubleOrNull()
                    val r = reorder.toDoubleOrNull()
                    if (name.isBlank() || q == null || r == null || q < 0 || r < 0) {
                        message = "Enter a name and valid quantities."
                    } else scope.launch {
                        val item = InventoryItem(editing?.id ?: 0, name.trim(), q, unit, stocked, expiry.ifBlank { null }, r)
                        runCatching { app.api.saveInventory(item) }.onSuccess { form = false; revision++; message = "" }
                            .onFailure { message = "Could not save. Check the dates and connection." }
                    }
                }) { Text("Save") }
                OutlinedButton(onClick = { form = false }) { Text("Cancel") }
            }
        }
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
    }
}
