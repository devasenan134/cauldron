package io.github.devasenan134.cauldron.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.devasenan134.cauldron.data.HouseholdState
import io.github.devasenan134.cauldron.data.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun HouseholdScreen(back: () -> Unit, openRecipe: (Int) -> Unit) {
    val app = app()
    val api = app.api
    val myEmail = (app.session.state.collectAsState().value as? Session.State.SignedIn)?.me?.email
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<HouseholdState?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("grocery") }
    var name by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var due by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<io.github.devasenan134.cauldron.data.HouseholdItem?>(null) }
    var confirmation by remember { mutableStateOf<Pair<String, String>?>(null) }

    val synced = app.sync.areas.collectAsState().value["household"]
    LaunchedEffect(synced) {
        while (isActive) {
            try { state = api.household() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e.message ?: "Could not load household"
            }
            delay(15000)
        }
    }
    fun action(method: String, path: String, body: JsonObject? = null, success: () -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                api.householdAction(method, path, body)
                state = api.household()
                error = ""
                success()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e.message ?: "Could not save household"
                runCatching { api.household() }.onSuccess { state = it }
            } finally { busy = false }
        }
    }
    fun reset() { name = ""; detail = ""; due = ""; editing = null }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Shared household", "Share groceries, fridge items and meals", back = back)
        Text("Everyone in this household can edit shared items. Your own recipes stay private unless you share them.")
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val home = state?.household
        if (state == null) CircularProgressIndicator()
        else if (home == null) {
            state?.invitations?.forEach { invite ->
                Text("Invitation from ${invite.ownerEmail}")
                Row {
                    TextButton(enabled = !busy, onClick = { action("POST", "/invitations/${invite.id}/accept") }) { Text("Accept") }
                    TextButton(enabled = !busy, onClick = { action("DELETE", "/invitations/${invite.id}") }) { Text("Decline") }
                }
            }
            Button(enabled = !busy, onClick = { action("POST", "") }) { Text("Create household") }
        } else {
            val myId = home.members.find { it.email == myEmail }?.id
            fun nameOf(id: Int): String = if (id == myId) "you" else
                home.members.find { it.id == id }?.let { it.name.ifBlank { it.email } } ?: "a former member"
            SectionLabel("Members")
            home.members.forEach { member ->
                Row {
                    Text(member.email + if (member.owner) " (owner)" else "", Modifier.weight(1f))
                    if (home.isOwner && !member.owner) TextButton(onClick = {
                        confirmation = "Remove ${member.email}?" to "/members/${member.id}"
                    }) { Text("Remove") }
                }
            }
            if (home.isOwner) {
                OutlinedTextField(email, { email = it }, label = { Text("Partner Google email") }, singleLine = true)
                Button(enabled = !busy && email.isNotBlank(), onClick = {
                    action("POST", "/invitations", buildJsonObject { put("email", email.trim()) }) { email = "" }
                }) { Text("Invite partner") }
                home.pending.forEach { invite ->
                    Row {
                        Text("${invite.email} · pending", Modifier.weight(1f))
                        TextButton(onClick = { action("DELETE", "/invitations/${invite.id}") }) { Text("Revoke") }
                    }
                }
            }
            SectionLabel("Shared recipes")
            Text("Members can cook, plan and copy these. Only the owner can change them. To share one of yours, open it and choose Share with household.",
                style = MaterialTheme.typography.bodySmall)
            home.recipes.forEach { recipe ->
                Row {
                    TextButton(onClick = { openRecipe(recipe.id) }, modifier = Modifier.weight(1f)) {
                        Text("${recipe.title} · shared by ${nameOf(recipe.ownerId)}", Modifier.fillMaxWidth())
                    }
                    if (recipe.ownerId == myId) TextButton(enabled = !busy, onClick = { action("DELETE", "/recipes/${recipe.id}") }) { Text("Stop sharing") }
                }
            }
            SectionLabel("Shared items")
            TextButton(enabled = !busy, onClick = {
                confirmation = "Copy your groceries, fridge items and upcoming meals for everyone to see and edit?" to "/import-personal"
            }) { Text("Copy my personal lists") }
            Text("Copies remain independent of your personal lists.")
            Row {
                listOf("grocery", "fridge", "meal").forEach { option ->
                    FilterChip(selected = kind == option, onClick = { kind = option }, label = { Text(option) })
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text("Item name") }, singleLine = true)
            OutlinedTextField(detail, { detail = it }, label = { Text("Details") })
            OutlinedTextField(due, { due = it }, label = { Text("Due date (YYYY-MM-DD)") }, singleLine = true)
            Row {
                Button(enabled = !busy && name.isNotBlank(), onClick = {
                    val item = editing
                    val body = buildJsonObject {
                        put("kind", kind); put("name", name.trim()); put("detail", detail.trim())
                        if (due.isNotBlank()) put("due_on", due.trim())
                        put("checked", item?.checked ?: false)
                        if (item != null) put("revision", item.revision)
                    }
                    action(if (item == null) "POST" else "PUT", if (item == null) "/items" else "/items/${item.id}", body) { reset() }
                }) { Text(if (editing == null) "Add item" else "Save item") }
                if (editing != null) TextButton(onClick = { reset() }) { Text("Cancel") }
            }
            home.items.forEach { item ->
                Row {
                    Checkbox(checked = item.checked, onCheckedChange = { checked ->
                        action("PUT", "/items/${item.id}", buildJsonObject {
                            put("kind", item.kind); put("name", item.name); put("detail", item.detail)
                            item.dueOn?.let { put("due_on", it) }
                            put("checked", checked); put("revision", item.revision)
                        })
                    })
                    Column(Modifier.weight(1f)) {
                        Text(item.name)
                        Text(listOfNotNull(item.kind, item.detail.takeIf { it.isNotBlank() }, item.dueOn).joinToString(" · "))
                        val byline = listOfNotNull(item.addedBy?.let { "Added by ${nameOf(it)}" }, item.updatedBy?.let { "changed by ${nameOf(it)}" })
                        if (byline.isNotEmpty()) Text(byline.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        editing = item; kind = item.kind; name = item.name; detail = item.detail; due = item.dueOn ?: ""
                    }) { Text("Edit") }
                    TextButton(onClick = { confirmation = "Delete ${item.name}?" to "/items/${item.id}?revision=${item.revision}" }) { Text("Delete") }
                }
            }
            TextButton(onClick = {
                if (home.isOwner) confirmation = "Delete the shared household for everyone?" to ""
                else confirmation = "Leave this household?" to "/leave"
            }) { Text(if (home.isOwner) "Delete household" else "Leave household") }
        }
    }
    confirmation?.let { (message, path) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(message) },
            confirmButton = { TextButton(onClick = {
                confirmation = null
                action(if (path == "/leave" || path == "/import-personal") "POST" else "DELETE", path)
            }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } })
    }
}
