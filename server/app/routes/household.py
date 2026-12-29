"""Opt-in household sharing with explicit membership and revision checks."""
import re
from datetime import date
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import update
from sqlalchemy.exc import IntegrityError
from sqlmodel import Field, Session, SQLModel, col, delete, select

from ..db import get_session
from ..deps import current_user
from ..household_models import Household, HouseholdInvite, HouseholdItem, HouseholdMember, HouseholdRecipe, timestamp
from ..models import GroceryItem, PlanEntry, Recipe, User
from .recipes import LIBRARY_SOURCES, owned_recipe
from ..users import blocked_emails

router = APIRouter(prefix="/household", tags=["household"])


def membership(session: Session, user: User) -> HouseholdMember | None:
    return session.exec(select(HouseholdMember).where(HouseholdMember.user_id == user.id)).first()


def current_household(session: Session, user: User, owner: bool = False) -> Household:
    member = membership(session, user)
    home = session.get(Household, member.household_id) if member else None
    if not home:
        raise HTTPException(404, "Join or create a household first")
    if owner and home.owner_id != user.id:
        raise HTTPException(403, "Only the household owner can do this")
    return home


def save(session: Session) -> None:
    try:
        session.commit()
    except IntegrityError as exc:
        session.rollback()
        raise HTTPException(409, "The household changed. Refresh and try again.") from exc


@router.get("")
def state(session: Session = Depends(get_session), user: User = Depends(current_user)):
    member = membership(session, user)
    home = session.get(Household, member.household_id) if member else None
    incoming = session.exec(select(HouseholdInvite).where(HouseholdInvite.email == user.email)).all()
    invitations = []
    for invite in incoming:
        invited_home = session.get(Household, invite.household_id)
        owner = session.get(User, invited_home.owner_id) if invited_home else None
        if owner:
            invitations.append({"id": invite.id, "owner_email": owner.email})
    if not home:
        return {"household": None, "invitations": invitations}
    members = session.exec(select(HouseholdMember).where(HouseholdMember.household_id == home.id)).all()
    people = []
    for entry in members:
        person = session.get(User, entry.user_id)
        if person:
            people.append({"id": person.id, "email": person.email, "name": person.name,
                           "owner": person.id == home.owner_id})
    pending = []
    if home.owner_id == user.id:
        pending = [{"id": i.id, "email": i.email} for i in session.exec(
            select(HouseholdInvite).where(HouseholdInvite.household_id == home.id))]
    items = session.exec(select(HouseholdItem).where(HouseholdItem.household_id == home.id)
                         .order_by(HouseholdItem.id)).all()
    recipes = session.exec(select(Recipe).join(HouseholdRecipe, HouseholdRecipe.recipe_id == Recipe.id)
                           .where(HouseholdRecipe.household_id == home.id, Recipe.hidden == False)  # noqa: E712
                           .order_by(Recipe.title)).all()
    return {"household": {"recipes": [{"id": r.id, "title": r.title, "image_url": r.image_url, "owner_id": r.owner_id}
                                      for r in recipes],
                          "id": home.id, "is_owner": home.owner_id == user.id, "members": people,
                          "pending": pending, "items": [i.model_dump(mode="json", exclude={"source_key"}) for i in items]},
            "invitations": invitations}


@router.post("")
def create(session: Session = Depends(get_session), user: User = Depends(current_user)):
    if membership(session, user):
        raise HTTPException(409, "You already belong to a household")
    home = Household(owner_id=user.id)
    session.add(home)
    try:
        session.flush()
        session.add(HouseholdMember(household_id=home.id, user_id=user.id))
        save(session)
    except IntegrityError as exc:
        session.rollback()
        raise HTTPException(409, "You already belong to a household") from exc
    return state(session, user)


class InviteIn(SQLModel):
    email: str = Field(max_length=254)


@router.post("/invitations")
def invite(body: InviteIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    home = current_household(session, user, owner=True)
    email = body.email.strip().lower()
    if not re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", email) or email in blocked_emails() or email == user.email:
        raise HTTPException(422, "Enter an eligible partner email")
    other = session.exec(select(User).where(User.email == email)).first()
    if other and membership(session, other):
        raise HTTPException(409, "This account already belongs to a household")
    session.add(HouseholdInvite(household_id=home.id, email=email))
    save(session)
    return state(session, user)


@router.post("/invitations/{invite_id}/accept")
def accept(invite_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    invitation = session.get(HouseholdInvite, invite_id)
    if not invitation or invitation.email != user.email:
        raise HTTPException(404, "Invitation not found")
    if membership(session, user):
        raise HTTPException(409, "You already belong to a household")
    session.add(HouseholdMember(household_id=invitation.household_id, user_id=user.id))
    session.delete(invitation)
    save(session)
    return state(session, user)


@router.delete("/invitations/{invite_id}")
def cancel(invite_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    invitation = session.get(HouseholdInvite, invite_id)
    if not invitation:
        raise HTTPException(404, "Invitation not found")
    home = session.get(Household, invitation.household_id)
    if invitation.email != user.email and (not home or home.owner_id != user.id):
        raise HTTPException(404, "Invitation not found")
    session.delete(invitation)
    save(session)
    return {"ok": True}


@router.delete("/members/{user_id}")
def remove_member(user_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    home = current_household(session, user)
    if user_id == home.owner_id or (user.id != home.owner_id and user.id != user_id):
        raise HTTPException(403, "The owner can remove members, or members can leave")
    member = session.exec(select(HouseholdMember).where(
        HouseholdMember.household_id == home.id, HouseholdMember.user_id == user_id)).first()
    if not member:
        raise HTTPException(404, "Member not found")
    session.delete(member)
    # Their recipes go with them; items they added stay, as the household's.
    session.exec(delete(HouseholdRecipe).where(
        HouseholdRecipe.household_id == home.id,
        col(HouseholdRecipe.recipe_id).in_(select(Recipe.id).where(Recipe.owner_id == user_id))))
    save(session)
    return {"ok": True}


@router.post("/leave")
def leave(session: Session = Depends(get_session), user: User = Depends(current_user)):
    return remove_member(user.id, session, user)


@router.delete("")
def delete_home(session: Session = Depends(get_session), user: User = Depends(current_user)):
    home = current_household(session, user, owner=True)
    session.delete(home)  # SQLite foreign keys cascade to members, invitations and items.
    save(session)
    return {"ok": True}


@router.put("/recipes/{recipe_id}")
def share_recipe(recipe_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Show one of your recipes to the household."""
    home = current_household(session, user)
    recipe = owned_recipe(session, recipe_id, user, edit=True)
    if recipe.source in LIBRARY_SOURCES:
        raise HTTPException(422, "Library recipes aren't yours to share")
    if not session.exec(select(HouseholdRecipe).where(HouseholdRecipe.household_id == home.id,
                                                      HouseholdRecipe.recipe_id == recipe.id)).first():
        session.add(HouseholdRecipe(household_id=home.id, recipe_id=recipe.id))
        save(session)
    return {"ok": True}


@router.delete("/recipes/{recipe_id}")
def unshare_recipe(recipe_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Stop sharing your recipe. Copies members made, and meals they already planned, stay."""
    home = current_household(session, user)
    owned_recipe(session, recipe_id, user, edit=True)
    session.exec(delete(HouseholdRecipe).where(HouseholdRecipe.household_id == home.id,
                                               HouseholdRecipe.recipe_id == recipe_id))
    save(session)
    return {"ok": True}


class ItemIn(SQLModel):
    kind: Literal["grocery", "fridge", "meal"]
    name: str = Field(min_length=1, max_length=160)
    detail: str = Field(default="", max_length=500)
    due_on: date | None = None
    checked: bool = False


class ItemUpdate(ItemIn):
    revision: int = Field(ge=1)


def clean(body: ItemIn) -> dict:
    name = body.name.strip()
    if not name:
        raise HTTPException(422, "Name is required")
    return {"kind": body.kind, "name": name, "detail": body.detail.strip(),
            "due_on": body.due_on, "checked": body.checked}


@router.post("/items")
def add_item(body: ItemIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    home = current_household(session, user)
    item = HouseholdItem(household_id=home.id, added_by=user.id, **clean(body))
    session.add(item)
    save(session)
    session.refresh(item)
    return item


@router.post("/import-personal")
def import_personal(session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Copy the caller's private lists into the shared space after explicit consent."""
    from .inventory import InventoryItem
    home = current_household(session, user)
    existing = set(session.exec(select(HouseholdItem.source_key).where(HouseholdItem.household_id == home.id)))
    count = 0

    def copy(kind, source_id, name, detail="", due=None, checked=False):
        nonlocal count
        key = f"{user.id}:{kind}:{source_id}"
        if key not in existing and name.strip():
            session.add(HouseholdItem(household_id=home.id, kind=kind, name=name.strip()[:160],
                                      detail=detail[:500], due_on=due, checked=checked, source_key=key, added_by=user.id))
            existing.add(key)
            count += 1

    for item in session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id)):
        copy("grocery", item.id, item.name, " · ".join(filter(None, (item.amount, item.aisle))), checked=item.checked)
    for item in session.exec(select(InventoryItem).where(InventoryItem.owner_id == user.id)):
        copy("fridge", item.id, item.name, f"{item.quantity:g} {item.unit}".strip(), item.expires_on)
    for entry in session.exec(select(PlanEntry).where(PlanEntry.owner_id == user.id, PlanEntry.day >= date.today())):
        recipe = session.get(Recipe, entry.recipe_id) if entry.recipe_id else None
        copy("meal", entry.id, recipe.title if recipe else entry.title, entry.meal, entry.day, bool(entry.status))
    save(session)
    return {"copied": count}


@router.put("/items/{item_id}")
def update_item(item_id: int, body: ItemUpdate, session: Session = Depends(get_session),
                user: User = Depends(current_user)):
    home = current_household(session, user)
    result = session.exec(update(HouseholdItem).where(HouseholdItem.id == item_id,
        HouseholdItem.household_id == home.id, HouseholdItem.revision == body.revision)
        .values(**clean(body), revision=body.revision + 1, updated_at=timestamp(), updated_by=user.id))
    if result.rowcount != 1:
        session.rollback()
        raise HTTPException(409, "Item changed or was removed. Refresh and try again.")
    save(session)
    return session.get(HouseholdItem, item_id)


@router.delete("/items/{item_id}")
def delete_item(item_id: int, revision: int, session: Session = Depends(get_session),
                user: User = Depends(current_user)):
    home = current_household(session, user)
    item = session.exec(select(HouseholdItem).where(HouseholdItem.id == item_id,
        HouseholdItem.household_id == home.id, HouseholdItem.revision == revision)).first()
    if not item:
        raise HTTPException(409, "Item changed or was removed. Refresh and try again.")
    session.delete(item)
    save(session)
    return {"ok": True}
