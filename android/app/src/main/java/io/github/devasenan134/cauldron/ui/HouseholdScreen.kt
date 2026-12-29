package io.github.devasenan134.cauldron.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    var form by remember { mutableStateOf(false) }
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
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Shared household", back = back)
        Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp)) {
            Text("Everyone in this household can see and edit shared items. Your own recipes stay private unless you share them.", color = C.muted, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
            if (error.isNotEmpty()) Text(error, color = C.danger, modifier = Modifier.padding(bottom = 12.dp))
            val home = state?.household
            if (state == null) CircularProgressIndicator(color = C.go)
            else if (home == null) {
                state?.invitations?.forEach { invite ->
                    Card {
                        Text("Invitation from ${invite.ownerEmail}", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InkButton("Accept", !busy) { action("POST", "/invitations/${invite.id}/accept") }
                            QuietButton("Decline", !busy) { action("DELETE", "/invitations/${invite.id}") }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                InkButton("Create household", !busy) { action("POST", "") }
            } else {
                val myId = home.members.find { it.email == myEmail }?.id
                fun nameOf(id: Int): String = if (id == myId) "you" else
                    home.members.find { it.id == id }?.let { it.name.ifBlank { it.email } } ?: "a former member"
                SectionLabel("Members")
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        home.members.forEach { member ->
                            Line(member.name.ifBlank { member.email } + if (member.owner) " · owner" else "", member.email) {
                                if (home.isOwner && !member.owner) SmallAction("Remove", !busy) { confirmation = "Remove ${member.email}?" to "/members/${member.id}" }
                            }
                        }
                        if (home.isOwner) {
                            home.pending.forEach { invite ->
                                Line(invite.email, "Invited, not accepted yet") { SmallAction("Revoke", !busy) { action("DELETE", "/invitations/${invite.id}") } }
                            }
                            OutlinedTextField(email, { email = it }, label = { Text("Partner's Google email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            InkButton("Invite", !busy && email.isNotBlank()) {
                                action("POST", "/invitations", buildJsonObject { put("email", email.trim()) }) { email = "" }
                            }
                        }
                    }
                }
                SectionLabel("Shared recipes")
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        home.recipes.forEach { recipe ->
                            Line(recipe.title, "Shared by ${nameOf(recipe.ownerId)}", onClick = { openRecipe(recipe.id) }) {
                                if (recipe.ownerId == myId) SmallAction("Stop sharing", !busy) { action("DELETE", "/recipes/${recipe.id}") }
                            }
                        }
                        Text("Members can cook, plan and copy these. Only the owner can change them. To share one of yours, open it and choose Share with household.",
                            color = C.muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                listOf("grocery" to "Groceries", "fridge" to "Fridge", "meal" to "Meals").forEach { (k, label) ->
                    SectionLabel(label)
                    Card {
                        val items = home.items.filter { it.kind == k }
                        if (items.isEmpty()) Text("Nothing shared yet.", color = C.muted)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items.forEach { item ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = item.checked, colors = CheckboxDefaults.colors(checkedColor = C.go, checkmarkColor = C.onGo),
                                        modifier = Modifier.offset(x = (-12).dp).size(36.dp), onCheckedChange = { checked ->
                                            action("PUT", "/items/${item.id}", buildJsonObject {
                                                put("kind", item.kind); put("name", item.name); put("detail", item.detail)
                                                item.dueOn?.let { put("due_on", it) }
                                                put("checked", checked); put("revision", item.revision)
                                            })
                                        })
                                    Line(item.name, listOfNotNull(item.detail.takeIf { it.isNotBlank() }, item.dueOn?.let { "${weekdayShort(it)}, ${monthDay(it)}" },
                                        item.addedBy?.let { "added by ${nameOf(it)}" }, item.updatedBy?.let { "changed by ${nameOf(it)}" }).joinToString(" · ")) {
                                        SmallAction("Edit", !busy) { editing = item; kind = item.kind; name = item.name; detail = item.detail; due = item.dueOn ?: ""; form = true }
                                        SmallAction("Delete", !busy) { confirmation = "Delete ${item.name}?" to "/items/${item.id}?revision=${item.revision}" }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkButton("Add shared item", !busy) { reset(); form = true }
                }
                SectionLabel("Start from your own lists")
                Card {
                    Text("Copies your groceries, fridge and upcoming meals here. The copies are shared, and stay independent of your personal lists.", color = C.muted, style = MaterialTheme.typography.bodySmall)
                    QuietButton("Copy my personal lists", !busy, Modifier.padding(top = 8.dp)) {
                        confirmation = "Copy your groceries, fridge items and upcoming meals for everyone to see and edit?" to "/import-personal"
                    }
                }
                TextButton(modifier = Modifier.padding(top = 16.dp), contentPadding = PaddingValues(0.dp), onClick = {
                    confirmation = if (home.isOwner) "Delete the shared household for everyone?" to "" else "Leave this household?" to "/leave"
                }) { Text(if (home.isOwner) "Delete household" else "Leave household", color = C.danger) }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    if (form) AlertDialog(
        onDismissRequest = { form = false },
        title = { Text(if (editing == null) "Add shared item" else "Edit shared item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("grocery" to "Grocery", "fridge" to "Fridge", "meal" to "Meal").forEach { (value, label) ->
                        FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(label) })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(detail, { detail = it }, label = { Text("Amount or notes") }, modifier = Modifier.fillMaxWidth())
                DateField("Date (optional)", due.ifBlank { null }, { due = it ?: "" }, Modifier.fillMaxWidth(), optional = true)
                if (error.isNotEmpty()) Text(error, color = C.danger, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && name.isNotBlank(), onClick = {
                val item = editing
                val body = buildJsonObject {
                    put("kind", kind); put("name", name.trim()); put("detail", detail.trim())
                    if (due.isNotBlank()) put("due_on", due)
                    put("checked", item?.checked ?: false)
                    if (item != null) put("revision", item.revision)
                }
                action(if (item == null) "POST" else "PUT", if (item == null) "/items" else "/items/${item.id}", body) { reset(); form = false }
            }) { Text("Save", color = C.goText, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = { form = false }) { Text("Cancel") } },
    )
    confirmation?.let { (message, path) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(message) },
            confirmButton = { TextButton(onClick = {
                confirmation = null
                action(if (path == "/leave" || path == "/import-personal") "POST" else "DELETE", path)
            }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } })
    }
}

/** A name with a line under it, and its actions at the end of the row. */
@Composable
private fun Line(title: String, sub: String, onClick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (onClick != null) Modifier.pressable(onClick, 0.98f) else Modifier)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.offset(x = 8.dp)) { actions() } // the text, not its touch area, lines up with the card
    }
}

@Composable
private fun SmallAction(text: String, enabled: Boolean, onClick: () -> Unit) =
    TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(text, color = C.ink, fontWeight = FontWeight.SemiBold) }

@Composable
private fun InkButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = C.ink, contentColor = C.bg)) { Text(text, fontWeight = FontWeight.Bold) }

@Composable
private fun QuietButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, enabled = enabled, modifier = modifier) { Text(text, color = C.ink) }
