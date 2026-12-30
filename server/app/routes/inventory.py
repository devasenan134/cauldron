from datetime import date, timedelta

from fastapi import APIRouter, Depends, HTTPException
from sqlmodel import Field, SQLModel, Session, select

from ..db import get_session
from ..deps import current_user
from ..models import Ingredient, Recipe, User
from .recipes import visible

router = APIRouter(prefix="/inventory", tags=["inventory"])


class InventoryItem(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    name: str
    quantity: float = 1
    unit: str = ""
    stocked_on: date = Field(default_factory=date.today)
    expires_on: date | None = None
    reorder_at: float = 0
    once: str | None = Field(default=None, index=True)  # the app's name for this add, as for a plan entry


class InventoryIn(SQLModel):
    name: str
    quantity: float = Field(default=1, ge=0)
    unit: str = ""
    stocked_on: date = Field(default_factory=date.today)
    expires_on: date | None = None
    reorder_at: float = Field(default=0, ge=0)
    once: str | None = Field(default=None, max_length=64)


def items_for(session: Session, user: User) -> list[InventoryItem]:
    return list(session.exec(select(InventoryItem).where(InventoryItem.owner_id == user.id)))


def item_for(session: Session, user: User, item_id: int) -> InventoryItem:
    item = session.get(InventoryItem, item_id)
    if item is None or item.owner_id != user.id:
        raise HTTPException(404, "Inventory item not found")
    return item


def check(body: InventoryIn) -> None:
    if not body.name.strip():
        raise HTTPException(422, "Name is required")
    if body.expires_on and body.expires_on < body.stocked_on:
        raise HTTPException(422, "Expiry must be on or after the stocking date")


@router.get("", response_model=list[InventoryItem])
def list_inventory(session: Session = Depends(get_session), user: User = Depends(current_user)):
    return items_for(session, user)


@router.post("", response_model=InventoryItem)
def add_inventory(body: InventoryIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    check(body)
    if body.once:
        there = session.exec(select(InventoryItem).where(InventoryItem.owner_id == user.id, InventoryItem.once == body.once)).first()
        if there:
            return there
    item = InventoryItem(owner_id=user.id, **body.model_dump())
    item.name = item.name.strip()
    session.add(item)
    session.commit()
    session.refresh(item)
    return item


@router.put("/{item_id}", response_model=InventoryItem)
def update_inventory(item_id: int, body: InventoryIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    check(body)
    item = item_for(session, user, item_id)
    for key, value in body.model_dump(exclude={"once"}).items():
        setattr(item, key, value)
    item.name = item.name.strip()
    session.add(item)
    session.commit()
    session.refresh(item)
    return item


@router.delete("/{item_id}")
def delete_inventory(item_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    session.delete(item_for(session, user, item_id))
    session.commit()
    return {"ok": True}


@router.get("/suggestions/recipes")
def suggested_recipes(session: Session = Depends(get_session), user: User = Depends(current_user)):
    today = date.today()
    soon = today + timedelta(days=3)
    names = {i.name.strip().casefold() for i in items_for(session, user)
             if i.quantity > 0 and i.expires_on and today <= i.expires_on <= soon}
    if not names:
        return []
    recipes = list(session.exec(select(Recipe).where(visible(user))))
    ingredients = session.exec(select(Ingredient).where(Ingredient.recipe_id.in_([r.id for r in recipes]))).all()
    matches: dict[int, set[str]] = {}
    for ingredient in ingredients:
        name = ingredient.name.strip().casefold()
        if name in names:
            matches.setdefault(ingredient.recipe_id, set()).add(name)
    return [{"id": r.id, "title": r.title, "ingredients": sorted(matches[r.id])}
            for r in sorted((r for r in recipes if r.id in matches),
                            key=lambda r: (-len(matches[r.id]), r.title.casefold()))]
