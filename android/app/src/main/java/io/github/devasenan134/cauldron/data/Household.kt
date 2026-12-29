package io.github.devasenan134.cauldron.data

import kotlinx.serialization.Serializable

@Serializable data class HouseholdState(val household: HouseholdView? = null, val invitations: List<HouseholdInvitation> = emptyList())
@Serializable data class HouseholdView(val id: Int, val isOwner: Boolean, val members: List<HouseholdPerson>,
    val pending: List<HouseholdPending>, val items: List<HouseholdItem>,
    val recipes: List<HouseholdRecipe> = emptyList())
@Serializable data class HouseholdPerson(val id: Int, val email: String, val name: String, val owner: Boolean)
@Serializable data class HouseholdPending(val id: Int, val email: String)
@Serializable data class HouseholdInvitation(val id: Int, val ownerEmail: String)
@Serializable data class HouseholdItem(val id: Int, val kind: String, val name: String, val detail: String = "",
    val dueOn: String? = null, val checked: Boolean = false, val revision: Int,
    val addedBy: Int? = null, val updatedBy: Int? = null)
@Serializable data class HouseholdRecipe(val id: Int, val title: String, val ownerId: Int)
