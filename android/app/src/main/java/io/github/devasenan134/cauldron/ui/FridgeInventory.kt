package io.github.devasenan134.cauldron.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.devasenan134.cauldron.data.InventoryItem
import kotlinx.coroutines.launch
import java.time.LocalDate

private const val EXPIRY_DAYS = 3L

/** What's in the fridge: add a line, tap an item to edit it, send it to the grocery list. */
@Composable
fun FridgeInventory(modifier: Modifier = Modifier) {
    val app = app()
    val scope = rememberCoroutineScope()
    val inventory by app.kitchen.inventory.collectAsState()
    val failed by app.kitchen.failed.collectAsState()
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<InventoryItem?>(null) }
    var removing by remember { mutableStateOf<InventoryItem?>(null) }
    var added by remember { mutableStateOf(emptySet<Int>()) }
    var message by remember { mutableStateOf<String?>(null) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK)
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text = it }
    }
    fun act(block: suspend () -> Unit) = scope.launch { message = null; try { block() } catch (e: Exception) { message = e.friendly() } }
    fun quickAdd() {
        if (text.isBlank()) return
        val line = text
        val (name, amount) = splitAmount(line)
        val m = Regex("""^([\d.,]+)\s*(.*)$""").find(amount)
        text = ""
        scope.launch {
            message = null
            try {
                app.kitchen.save(InventoryItem(name = name, quantity = m?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 1.0,
                    unit = m?.groupValues?.get(2).orEmpty(), stockedOn = today()))
            } catch (e: Exception) { message = e.friendly(); if (text.isEmpty()) text = line }
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("In the fridge") {
            TextButton(onClick = { editing = InventoryItem(name = "", stockedOn = today()) }) { Text("+ With dates", color = C.ink, fontWeight = FontWeight.SemiBold) }
        }
        AddPill(text, { text = it }, ::quickAdd, hint = "Add, e.g. “Milk 1 L”") {
            Box(Modifier.size(44.dp).clip(CircleShape).pressable({
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                runCatching { voice.launch(intent) }.onFailure { message = "This phone has no speech recognition." }
            }, 0.85f), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Mic, "Say an item", tint = C.muted) }
        }
        message?.let { Text(it, color = C.danger, style = MaterialTheme.typography.bodySmall) }
        val items = inventory
        when {
            items == null -> if (failed) Text("Couldn't load the fridge.", color = C.danger)
            items.isEmpty() -> Text("Nothing here yet. Add what's in your fridge to see what you can cook with it, and what to buy for your plan.", color = C.muted,
                modifier = Modifier.fillMaxWidth().background(C.surface, RoundedCornerShape(20.dp)).padding(16.dp))
            else -> Surface(color = C.surface, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 18.dp, end = 8.dp)) {
                    items.sortedWith(compareBy({ it.expiresOn ?: "9999" }, { it.name.lowercase() })).forEachIndexed { i, item ->
                        if (i > 0) Box(Modifier.padding(end = 10.dp).fillMaxWidth().height(1.dp).background(C.line))
                        ItemRow(item, item.id in added, edit = { editing = item }, remove = { removing = item },
                            toGrocery = { added = added + item.id; act { app.kitchen.toGrocery(listOf(item.name)) } })
                    }
                }
            }
        }
    }
    editing?.let { ItemDialog(it, onDismiss = { editing = null }) }
    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${item.name}?") },
            text = { Text("It comes off your fridge list.") },
            confirmButton = { TextButton(onClick = { removing = null; act { app.kitchen.remove(item.id) } }) { Text("Remove", color = C.danger, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun ItemRow(item: InventoryItem, added: Boolean, edit: () -> Unit, remove: () -> Unit, toGrocery: () -> Unit) {
    val low = item.quantity <= item.reorderAt
    val soon = item.expiresOn != null && item.expiresOn <= addDays(today(), EXPIRY_DAYS)
    val status = listOfNotNull(if (low) "Running low" else null, item.expiresOn?.let {
        val date = "${weekdayShort(it)}, ${monthDay(it)}"
        if (it < today()) "Expired $date" else if (it == today()) "Use today" else "Use by $date"
    }).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).pressable(edit, 0.98f).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (status.isNotEmpty()) Text(status, color = if (low || soon) C.pinkFg else C.muted, fontWeight = if (low || soon) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("${num(item.quantity)} ${item.unit}".trim(), color = C.muted, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp))
        }
        Box(Modifier.size(40.dp).clip(CircleShape).border(1.dp, C.line, CircleShape).pressable({ if (!added) toGrocery() }, 0.85f), contentAlignment = Alignment.Center) {
            Icon(if (added) Icons.Default.Check else Icons.Outlined.AddShoppingCart, if (added) "${item.name} is on the grocery list" else "Add ${item.name} to grocery",
                tint = if (added) C.goText else C.ink, modifier = Modifier.size(18.dp))
        }
        Box(Modifier.size(40.dp).clip(CircleShape).pressable(remove, 0.85f), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Close, "Remove ${item.name}", tint = C.faint, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ItemDialog(item: InventoryItem, onDismiss: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(item) }
    var quantity by remember { mutableStateOf(num(item.quantity)) }
    var reorder by remember { mutableStateOf(num(item.reorderAt)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    fun save() {
        val q = quantity.replace(',', '.').toDoubleOrNull()
        val r = reorder.ifBlank { "0" }.replace(',', '.').toDoubleOrNull()
        if (draft.name.isBlank() || q == null || r == null || q < 0 || r < 0) { error = "Give it a name and valid amounts."; return }
        busy = true
        scope.launch {
            try {
                app.kitchen.save(draft.copy(name = draft.name.trim(), quantity = q, unit = draft.unit.trim(), reorderAt = r)); onDismiss()
            } catch (e: Exception) { error = e.friendly() } finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (item.id == 0) "Add to the fridge" else "Edit item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(quantity, { quantity = it }, label = { Text("How much") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
                    OutlinedTextField(draft.unit, { draft = draft.copy(unit = it) }, label = { Text("Unit") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField("Bought on", draft.stockedOn, { draft = draft.copy(stockedOn = it ?: today()) }, Modifier.weight(1f))
                    DateField("Use by", draft.expiresOn, { draft = draft.copy(expiresOn = it) }, Modifier.weight(1f), optional = true)
                }
                OutlinedTextField(reorder, { reorder = it }, label = { Text("Remind me to buy more at") }, singleLine = true, keyboardOptions = number, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = C.danger, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = ::save) { Text("Save", color = C.goText, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A day, picked from a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: String?, onChange: (String?) -> Unit, modifier: Modifier = Modifier, optional: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(value?.let { monthDay(it) } ?: "", {}, readOnly = true, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        // Over the field, which would otherwise take the tap to focus itself.
        Box(Modifier.matchParentSize().pressable({ open = true }, 1f).semantics { contentDescription = "$label: ${value?.let { monthDay(it) } ?: "no date"}"; role = Role.Button })
    }
    if (open) {
        val day = 86_400_000L
        val state = rememberDatePickerState(initialSelectedDateMillis = (value?.let(LocalDate::parse) ?: LocalDate.now()).toEpochDay() * day)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false; state.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it / day).toString()) } }) { Text("OK", color = C.goText, fontWeight = FontWeight.Bold) } },
            dismissButton = {
                if (optional && value != null) TextButton(onClick = { open = false; onChange(null) }) { Text("No date") }
                TextButton(onClick = { open = false }) { Text("Cancel") }
            },
        ) { DatePicker(state) }
    }
}
