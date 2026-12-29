"""The fridge, the plan and the grocery list together: what you can cook with what's in, and what to
buy for the meals coming up."""
from datetime import date, timedelta

from fastapi import APIRouter, Depends
from sqlmodel import Field, Session, SQLModel, col, select

from ..db import get_session
from ..deps import current_user
from ..household_models import HouseholdItem, HouseholdMember
from ..kitchen_match import Amount, amount, core, in_cupboard, is_staple, parse_amount
from ..models import GroceryItem, Ingredient, PlanEntry, Recipe, User
from ..prep import ledger
from .grocery import NO_AMOUNT, Tally, TemplateItem, clean, tally
from .inventory import InventoryItem, items_for
from .recipes import visible

router = APIRouter(tags=["shopping"])
SOON = 3  # days: "use it soon"


class CookIdea(SQLModel):
    id: int
    title: str
    image_url: str | None
    total_minutes: int | None
    have: list[str]
    missing: list[str]
    cupboard: list[str]  # spices it takes: worth a look, not counted as missing
    use_soon: list[str]  # of have: what expires within three days


class Need(SQLModel):
    name: str
    amount: str  # what the meals take
    in_fridge: str  # how much of it you have, when it's not enough; "" for none
    aisle: str
    meals: list[str]
    on_list: bool  # already on the grocery list, not bought yet


class Alerts(SQLModel):
    until: date
    meals: int  # planned meals looked at
    first_day: date | None  # when the first of them is
    needs: list[Need]
    cupboard: list[str] = []  # spices they take that you don't track: worth a look before you shop
    low: list[str] = []  # fridge items at or below their reorder level, not on the list or in the cart


class Stock:
    """What's in the fridge, looked up by food. Expired and used-up items don't count."""

    def __init__(self, session: Session, user: User, day: date):
        self.items: dict[frozenset[str], list[Amount | None]] = {}  # None: some, but not how much
        self.soon: set[frozenset[str]] = set()
        for i in items_for(session, user):
            if i.quantity > 0 and not (i.expires_on and i.expires_on < day):
                self._add(i.name, amount(i.quantity, i.unit), i.expires_on, day)
        shared = session.exec(select(HouseholdItem).join(HouseholdMember, HouseholdMember.household_id == HouseholdItem.household_id)
                              .where(HouseholdMember.user_id == user.id, HouseholdItem.kind == "fridge", HouseholdItem.checked == False))  # noqa: E712
        own = {i.name.casefold() for i in items_for(session, user)}
        for i in shared:
            # Sharing copies your own items there: don't count them twice.
            if i.name.casefold() not in own and not (i.due_on and i.due_on < day):
                self._add(i.name, None, i.due_on, day)

    def _add(self, name: str, much: Amount | None, expires: date | None, day: date) -> None:
        if not (key := core(name)):
            return
        self.items.setdefault(key, []).append(much)
        if expires and expires <= day + timedelta(days=SOON):
            self.soon.add(key)

    def has(self, name: str) -> bool:
        return core(name) in self.items

    def short_of(self, name: str, need: list[Amount]) -> str | None:
        """None if there's enough; else what there is of it. Amounts that can't be compared count as enough."""
        have = self.items.get(core(name))
        if have is None:
            return ""
        if len(need) != 1 or any(h is None or h.kind != need[0].kind for h in have):
            return None
        total = sum(h.value for h in have if h)
        return None if total >= need[0].value * 0.95 else Amount(total, need[0].kind).text()


def amounts_of(t: Tally) -> list[Amount]:
    out = [amount(n, unit) for unit, n in t.counts.items()]
    return out + ([Amount(t.grams, "g")] if t.grams else [])


@router.get("/inventory/suggestions/cook", response_model=list[CookIdea])
def cook_ideas(day: date | None = None, limit: int = 24, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Recipes you can make with what's in the fridge: the ones with everything first, then the closest."""
    day = day or date.today()
    stock = Stock(session, user, day)
    made = ledger(session, user)
    preps = {made.kitchen.recipes[e.recipe_id].id for e in made.sessions if e.day and e.day <= day and made.left(e) > 0}
    if not stock.items and not preps:
        return []
    recipes = {r.id: r for r in session.exec(select(Recipe).where(visible(user), Recipe.is_prep == False))}  # noqa: E712
    ings: dict[int, list[Ingredient]] = {}
    for i in session.exec(select(Ingredient).join(Recipe, Recipe.id == Ingredient.recipe_id)
                          .where(visible(user), Recipe.is_prep == False).order_by(Ingredient.position)):  # noqa: E712
        ings.setdefault(i.recipe_id, []).append(i)
    out = []
    for rid, lines in ings.items():
        have, missing, soon, spices = {}, {}, {}, {}
        for i in lines:
            name, key = i.name.strip(), core(i.name)
            if not key or is_staple(name) or optional(i):
                continue
            if i.prep_id in preps or (key in stock.items):
                have[key] = name
                if key in stock.soon:
                    soon[key] = name
            else:
                (spices if in_cupboard(name) else missing)[key] = name
        if have:
            r = recipes[rid]
            out.append(CookIdea(id=rid, title=r.title, image_url=r.image_url, total_minutes=r.total_minutes,
                                have=list(have.values()), missing=list(missing.values()), cupboard=list(spices.values()), use_soon=list(soon.values())))
    out.sort(key=lambda c: (bool(c.missing), -len(c.use_soon) if not c.missing else 0,
                            -len(c.have) / (len(c.have) + len(c.missing)), -len(c.use_soon), c.title.casefold()))
    return out[:max(1, min(limit, 100))]


def plural(a: Amount) -> str:
    return a.text() + ("s" if a.kind not in ("g", "ml", "count") and a.value > 1 and not a.kind.endswith("s") else "")


def optional(i: Ingredient) -> bool:
    text = f"{i.label} {i.note}".casefold()
    return "optional" in text or "garnish" in text or "for serving" in text


def alerts_for(session: Session, user: User, day: date, days: int) -> Alerts:
    until = day + timedelta(days=max(0, min(days, 14)))
    entries = list(session.exec(select(PlanEntry).where(
        PlanEntry.owner_id == user.id, PlanEntry.day >= day, PlanEntry.day <= until,
        col(PlanEntry.recipe_id).is_not(None), col(PlanEntry.status).is_(None)).order_by(PlanEntry.day)))
    groceries = session.exec(select(GroceryItem).where(GroceryItem.owner_id == user.id)).all()
    in_cart = {core(g.name) for g in groceries if g.checked}
    on_list = {core(g.name) for g in groceries if not g.checked}
    low = [i.name for i in items_for(session, user) if i.quantity <= i.reorder_at and core(i.name) not in in_cart | on_list]
    if not entries:
        return Alerts(until=until, meals=0, first_day=None, needs=[], low=low)
    stock = Stock(session, user, day)
    # The same food can go by two names in two recipes: one line for it.
    merged: dict[frozenset[str], tuple[Tally, list[Amount], list[str]]] = {}
    for t in tally(session, user, entries).values():
        key = core(t.name)
        if not key or is_staple(t.name) or key in in_cart or (not t.counts and not t.grams and all(x in NO_AMOUNT for x in t.labels)):
            continue
        first, much, meals = merged.setdefault(key, (t, [], []))
        for a in amounts_of(t):
            same = next((n for n, b in enumerate(much) if b.kind == a.kind), None)
            if same is None:
                much.append(a)
            else:
                much[same] = Amount(much[same].value + a.value, a.kind)
        meals += [m for m in t.sources if m not in meals]
        first.aisle = first.aisle or t.aisle
        first.labels += [x for x in t.labels if x not in first.labels]
    needs, cupboard = [], []
    for key, (t, much, meals) in merged.items():
        have = stock.short_of(t.name, much)
        if have is None:
            continue
        if in_cupboard(t.name) and key not in on_list:
            cupboard.append(t.name)
            continue
        text = " + ".join(plural(a.to_buy()) for a in much) or ", ".join(t.labels)
        needs.append(Need(name=t.name, amount=text, in_fridge=have, aisle=t.aisle or "Other", meals=meals, on_list=key in on_list))
    needs.sort(key=lambda n: (n.on_list, n.aisle, n.name.casefold()))
    needed = {core(n.name) for n in needs}
    return Alerts(until=until, meals=len(entries), first_day=entries[0].day, needs=needs, cupboard=cupboard, low=[n for n in low if core(n) not in needed])


@router.get("/shopping/alerts", response_model=Alerts)
def alerts(day: date | None = None, days: int = 3, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """What the meals planned for the next days need that isn't in the fridge or already bought."""
    return alerts_for(session, user, day or date.today(), days)


class DaysIn(SQLModel):
    day: date | None = None
    days: int = 3


@router.post("/shopping/alerts/add", response_model=Alerts)
def add_needed(body: DaysIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """Put everything still needed, and what's running low, on the grocery list."""
    day = body.day or date.today()
    found = alerts_for(session, user, day, body.days)
    for t in clean(session, [TemplateItem(name=n) for n in found.low]):
        session.add(GroceryItem(owner_id=user.id, name=t["name"], aisle=t["aisle"], manual=True))
    for n in found.needs:
        if not n.on_list:
            session.add(GroceryItem(owner_id=user.id, name=n.name, amount=n.amount, aisle=n.aisle, manual=True, sources=n.meals))
    session.commit()
    return alerts_for(session, user, day, body.days)


class StockIn(SQLModel):
    ids: list[int] | None = Field(default=None)  # default: everything ticked off
    day: date | None = None


@router.post("/grocery/to-fridge")
def to_fridge(body: StockIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """You're back from the shop: what you bought moves from the grocery list to the fridge."""
    day = body.day or date.today()
    query = select(GroceryItem).where(GroceryItem.owner_id == user.id)
    query = query.where(GroceryItem.checked == True) if body.ids is None else query.where(col(GroceryItem.id).in_(body.ids))  # noqa: E712
    bought = session.exec(query).all()
    mine = items_for(session, user)
    for g in bought:
        quantity, unit = parse_amount(g.amount)
        much = amount(quantity, unit)
        # Top up the same thing in the same unit, unless it has a date: the new one keeps for longer.
        old = next((i for i in mine if i.name.casefold() == g.name.strip().casefold() and not i.expires_on
                    and amount(1, i.unit).kind == much.kind), None)
        if old:
            old.quantity = round(old.quantity + much.value / amount(1, old.unit).value, 3)
            old.stocked_on = day
        else:
            old = InventoryItem(owner_id=user.id, name=g.name.strip(), quantity=round(quantity, 3), unit=unit, stocked_on=day)
            mine.append(old)
        session.add(old)
        session.delete(g)
    session.commit()
    return {"moved": len(bought)}
