import math
from datetime import date

from fastapi import APIRouter, Depends, HTTPException
from sqlmodel import Session, SQLModel, col, delete, select

from ..db import get_session
from ..deps import current_user
from ..fridge import ENOUGH, Need, Stock
from ..kitchen_match import core
from ..models import GroceryTemplate, GroceryItem, Ingredient, PlanEntry, User
from ..nutrition import count_from_label
from ..prep import MAX_DEPTH, factor, ledger

router = APIRouter()

# Store walk order; unknown aisles go last.
AISLES = ["Produce", "Meat & Seafood", "Dairy & Eggs", "Bakery", "Deli", "Frozen", "Pantry", "Spices",
          "Condiments", "International", "Beverages", "Other"]
SKIP = {"water", "ice water", "ice cubes", "pasta water"}
NO_AMOUNT = {"", "to taste", "as needed", "for garnish", "for serving"}


class GenerateIn(SQLModel):
    start: date
    end: date
    include_queue: bool = False
    use_fridge: bool = True  # leave out what's in the fridge
    day: date | None = None  # today, where you are: meals before it are done with


class ItemIn(SQLModel):
    name: str
    amount: str = ""
    aisle: str = "Other"


class ItemPatch(SQLModel):
    name: str | None = None
    amount: str | None = None
    aisle: str | None = None
    checked: bool | None = None


def fmt_num(n: float) -> str:
    return f"{n:.1f}".rstrip("0").rstrip(".")


class Tally:
    """Adds up one grocery line across recipes: counts per unit, grams, and loose labels."""

    def __init__(self, name: str, aisle: str | None):
        self.name, self.aisle = name, aisle
        self.counts: dict[str, float] = {}
        self.grams = 0.0
        self.labels: list[str] = []
        self.sources: list[str] = []
        self.need = Need(name)  # the same, to compare with the fridge

    def add(self, ing: Ingredient, factor: float, source: str) -> None:
        self.aisle = self.aisle or ing.aisle
        self.need.add(ing, factor)
        if source not in self.sources:
            self.sources.append(source)
        unit = (ing.unit or "").lower()
        if ing.grams_source == "portion" and (n := count_from_label(ing.label or "", ing.amount)):
            key = "" if unit in ("", "ingredient") else unit.rstrip("s")
            self.counts[key] = self.counts.get(key, 0) + n * factor
        elif ing.grams is not None and ing.grams_source != "estimate":
            self.grams += ing.grams * factor
        elif (label := (ing.label or "").strip().lower()) not in NO_AMOUNT and label not in self.labels:
            self.labels.append(label)

    def amount(self, share: float = 1) -> str:
        """In words; share: only that much of it (what the fridge doesn't cover)."""
        parts = []
        for unit, n in self.counts.items():
            n = math.ceil(n * share - 1e-9)  # you buy whole onions, lemons, buns
            plural = unit and n > 1 and not unit.endswith("s")
            parts.append(f"{fmt_num(n)} {unit}{'s' if plural else ''}".strip())
        if grams := self.grams * share:
            parts.append(f"{fmt_num(grams / 1000)} kg" if grams >= 1000 else f"{round(grams)} g")
        text = " + ".join(parts)
        if self.labels:
            text = ", ".join(filter(None, [text, *self.labels]))
        return text


def tally(session: Session, user: User, entries: list[PlanEntry]) -> dict[str, Tally]:
    """What cooking these planned meals takes, by ingredient name. Preps already made aren't bought again."""
    book = ledger(session, user)
    kitchen = book.kitchen

    tallies: dict[str, Tally] = {}

    def buy(recipe_id: int, times: float, source: str, short: dict[int, float] | None, depth: int = 0) -> None:
        """Add times x the recipe's ingredients. short: prep grams to buy for (None: all of them)."""
        for ing in kitchen.ings.get(recipe_id, []):
            if ing.prep_id:
                need = (ing.grams or 0) * times
                take = need if short is None else min(need, short.get(ing.prep_id, 0))
                if short is not None:
                    short[ing.prep_id] = short.get(ing.prep_id, 0) - take
                full = kitchen.yield_of(ing.prep_id)
                if take > 0 and full and depth < MAX_DEPTH:
                    buy(ing.prep_id, take / full, kitchen.recipes[ing.prep_id].title, None, depth + 1)
                continue
            key = ing.name.strip().lower()
            if key in SKIP:
                continue
            tally = tallies.setdefault(key, Tally(ing.name.strip(), ing.aisle))
            tally.add(ing, times, source)

    for e in entries:
        recipe = kitchen.recipes[e.recipe_id]
        short = {p: g for (eid, p), g in book.short.items() if eid == e.id}
        buy(recipe.id, factor(e, recipe, kitchen), recipe.title, short)
    return tallies


def needs_of(session: Session, user: User, entries: list[PlanEntry]) -> dict[frozenset[str], Need]:
    """What the meals take, one line per food: recipes name the same one differently."""
    out: dict[frozenset[str], Need] = {}
    for t in tally(session, user, entries).values():
        if (key := core(t.name)) in out:
            out[key].merge(t.need)
        else:
            out[key] = t.need
    return out


def sorted_items(items: list[GroceryItem]) -> list[GroceryItem]:
    order = {a: i for i, a in enumerate(AISLES)}
    return sorted(items, key=lambda i: (i.checked, order.get(i.aisle, len(AISLES)), i.name.lower()))


@router.get("/grocery", response_model=list[GroceryItem])
def list_items(session: Session = Depends(get_session), user: User = Depends(current_user)):
    return sorted_items(list(session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id))))


@router.post("/grocery/generate", response_model=list[GroceryItem])
def generate(body: GenerateIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Rebuild the list from planned meals. Hand-added items stay; ticks carry over by name.

    Preps made in the range are bought for like any recipe. A meal using a prep takes it from the
    fridge or a planned prep session; whatever's not covered is bought as the prep's ingredients.
    What's in the fridge isn't bought again, except what earlier meals will use of it. When the
    amounts can't be compared, the item stays on the list. Meals already eaten need nothing.
    """
    in_range = (PlanEntry.day >= body.start) & (PlanEntry.day <= body.end)
    where = (in_range | col(PlanEntry.day).is_(None)) if body.include_queue else in_range
    to_cook = select(PlanEntry).where(PlanEntry.owner_id == user.id, col(PlanEntry.recipe_id).is_not(None), col(PlanEntry.status).is_(None))
    entries = [e for e in session.exec(to_cook.where(where)) if not (body.day and e.day and e.day < body.day)]
    tallies = tally(session, user, entries)
    today = body.day or date.today()
    stock = Stock(session, user, today) if body.use_fridge else None
    if stock:
        first = session.exec(to_cook.where(PlanEntry.day >= today, PlanEntry.day < body.start)).all()
        for need in needs_of(session, user, first).values():
            stock.draw(need)

    old = session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id, GroceryItem.manual == False)).all()  # noqa: E712
    was_checked = {i.name.lower() for i in old if i.checked}
    session.exec(delete(GroceryItem).where(GroceryItem.owner_id == user.id, GroceryItem.manual == False))  # noqa: E712
    for key, t in tallies.items():
        have = (stock.cover(t.need) if stock else 0) or 0
        if have >= ENOUGH:
            stock.draw(t.need)
            continue
        if have:
            stock.draw(t.need)
        session.add(GroceryItem(owner_id=user.id, name=t.name, amount=t.amount(1 - have), aisle=t.aisle or "Other",
                                sources=t.sources, checked=key in was_checked))
    session.commit()
    return list_items(session, user)


@router.post("/grocery", response_model=GroceryItem)
def add_item(body: ItemIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    if not body.name.strip():
        raise HTTPException(400, "name required")
    item = GroceryItem(owner_id=user.id, name=body.name.strip(), amount=body.amount, aisle=body.aisle, manual=True)
    session.add(item)
    session.commit()
    session.refresh(item)
    return item


def owned_item(session: Session, item_id: int, user: User) -> GroceryItem:
    item = session.get(GroceryItem, item_id)
    if item is None or item.owner_id != user.id:
        raise HTTPException(404, "item not found")
    return item


@router.patch("/grocery/{item_id}", response_model=GroceryItem)
def update_item(item_id: int, body: ItemPatch, session: Session = Depends(get_session), user: User = Depends(current_user)):
    item = owned_item(session, item_id, user)
    for k, v in body.model_dump(exclude_unset=True).items():
        if v is not None:
            setattr(item, k, v)
    session.add(item)
    session.commit()
    session.refresh(item)
    return item


@router.delete("/grocery/{item_id}")
def delete_item(item_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    session.delete(owned_item(session, item_id, user))
    session.commit()
    return {"ok": True}


@router.delete("/grocery")
def clear(checked_only: bool = True, session: Session = Depends(get_session), user: User = Depends(current_user)):
    stmt = delete(GroceryItem).where(GroceryItem.owner_id == user.id)
    if checked_only:
        stmt = stmt.where(GroceryItem.checked == True)  # noqa: E712
    session.exec(stmt)
    session.commit()
    return {"ok": True}


# --- templates: saved lists ("Weekly basics") to add in one go

class TemplateItem(SQLModel):
    name: str
    amount: str = ""
    aisle: str = "Other"


class TemplateIn(SQLModel):
    name: str
    items: list[TemplateItem] = []


class TemplateOut(SQLModel):
    id: int
    name: str
    items: list[TemplateItem]


def owned_template(session: Session, template_id: int, user: User) -> GroceryTemplate:
    t = session.get(GroceryTemplate, template_id)
    if t is None or t.owner_id != user.id:
        raise HTTPException(404, "template not found")
    return t


def clean(session: Session, items: list[TemplateItem]) -> list[dict]:
    """Drop blank lines; give items without an aisle one, from the food their name matches."""
    from ..foodlink import food_index
    from ..recipe_edit import aisle_for, guess_food
    index = None
    out = []
    for i in items:
        if not i.name.strip():
            continue
        aisle = i.aisle
        if aisle in ("", "Other"):
            index = index or food_index(session)
            aisle = aisle_for(guess_food(session, i.name, index)) or "Other"
        out.append({"name": i.name.strip(), "amount": i.amount.strip(), "aisle": aisle})
    return out


@router.get("/grocery/templates", response_model=list[TemplateOut])
def list_templates(session: Session = Depends(get_session), user: User = Depends(current_user)):
    return session.exec(select(GroceryTemplate).where(GroceryTemplate.owner_id == user.id).order_by(GroceryTemplate.name)).all()


@router.post("/grocery/templates", response_model=TemplateOut)
def create_template(body: TemplateIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    if not body.name.strip():
        raise HTTPException(400, "a template needs a name")
    t = GroceryTemplate(owner_id=user.id, name=body.name.strip(), items=clean(session, body.items))
    session.add(t)
    session.commit()
    session.refresh(t)
    return t


@router.post("/grocery/templates/from-list", response_model=TemplateOut)
def template_from_list(body: TemplateIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Save what's on your list now as a template."""
    items = session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id)).all()
    body.items = [TemplateItem(name=i.name, amount=i.amount, aisle=i.aisle) for i in items]
    return create_template(body, session, user)


@router.put("/grocery/templates/{template_id}", response_model=TemplateOut)
def update_template(template_id: int, body: TemplateIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    t = owned_template(session, template_id, user)
    t.name = body.name.strip() or t.name
    t.items = clean(session, body.items)
    session.add(t)
    session.commit()
    session.refresh(t)
    return t


@router.delete("/grocery/templates/{template_id}")
def delete_template(template_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    session.delete(owned_template(session, template_id, user))
    session.commit()
    return {"ok": True}


@router.post("/grocery/templates/{template_id}/apply", response_model=list[GroceryItem])
def apply_template(template_id: int, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Add the template's items to your list (skipping ones already on it and not bought yet)."""
    t = owned_template(session, template_id, user)
    have = {i.name.lower() for i in session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id, GroceryItem.checked == False))}  # noqa: E712
    for item in t.items:
        if item["name"].lower() not in have:
            session.add(GroceryItem(owner_id=user.id, name=item["name"], amount=item.get("amount", ""),
                                    aisle=item.get("aisle") or "Other", manual=True, sources=[t.name]))
    session.commit()
    return list_items(session, user)
