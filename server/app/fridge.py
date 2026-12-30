"""How much of what a meal takes is in the fridge, and taking it out when the meal is cooked.

A recipe says "2 onions" or "300 g onion", and the fridge says "1 kg" or "6". They're compared in the
same unit when they have one, else by weight. When there's no telling ("some milk"), the answer is
None, and nothing is taken.
"""
from dataclasses import dataclass, field
from datetime import date, timedelta
from types import SimpleNamespace

from sqlmodel import Session, select

from .household_models import HouseholdItem, HouseholdMember
from .kitchen_match import Amount, amount, core, same_food
from .models import Ingredient, PlanEntry, Recipe, User
from .nutrition import VOLUME_ML, count_from_label, unit_weight, volume_in_label
from .routes.inventory import InventoryItem, items_for

SOON = 3  # days: "use it soon"
ENOUGH = 0.95  # nobody shops for the last 10 g


@dataclass
class Need:
    """What the meals take of one food: per unit, and the weight of all of it when that's known."""
    name: str
    much: dict[str, float] = field(default_factory=dict)  # Amount.kind -> how many
    grams: float = 0
    vague: bool = False  # part of it has no amount ("to taste"), so the weight isn't all of it
    each: dict[str, float] = field(default_factory=dict)  # kind -> grams of one, as the recipe has it

    def add(self, ing: Ingredient, times: float) -> None:
        n = None
        if ing.grams_source == "portion" and (n := count_from_label(ing.label or "", ing.amount)):
            unit = (ing.unit or "").lower()
            a = amount(n, "" if unit == "ingredient" else unit)
            if ing.grams and a.value:
                self.each[a.kind] = ing.grams / a.value
        elif ing.grams is not None and (ing.grams_source != "estimate" or volume_in_label(ing.label or "", None)):
            a = Amount(ing.grams, "g")
        else:
            self.vague = True
            return
        self.much[a.kind] = self.much.get(a.kind, 0) + a.value * times
        if ing.grams is None:
            self.vague = True
        else:
            self.grams += ing.grams * times

    def merge(self, other: "Need") -> None:
        for kind, n in other.much.items():
            self.much[kind] = self.much.get(kind, 0) + n
        self.grams += other.grams
        self.vague = self.vague or other.vague
        self.each = other.each | self.each

    def part(self, share: float) -> Amount | None:
        """That share of it, in its own unit (by weight when it's in several)."""
        if len(self.much) == 1:
            kind, n = next(iter(self.much.items()))
            return Amount(n * share, kind)
        return Amount(self.grams * share, "g") if self.grams and not self.vague else None


@dataclass
class Lot:
    """One fridge item. much is None when there's some, but not how much."""
    much: Amount | None
    expires: date | None = None
    item: InventoryItem | None = None

    def share(self, need: Need) -> float | None:
        """This much of the need: 0.5 is half of it. None when they can't be compared."""
        if self.much is None or not need.much:
            return None
        if len(need.much) == 1 and (n := need.much.get(self.much.kind)):
            return self.much.value / n
        grams = self.grams(need)
        return grams / need.grams if grams is not None and need.grams and not need.vague else None

    def grams(self, need: Need) -> float | None:
        kind, n = self.much.kind, self.much.value
        if kind in ("g", "ml"):  # near enough for milk, stock and yogurt
            return n
        if kind in need.each:
            return n * need.each[kind]
        if kind in VOLUME_ML:
            return n * VOLUME_ML[kind]
        # "6" tomatoes. Not "1": that's also what an item gets when nobody said how much.
        if kind == "count" and n != 1:
            one = unit_weight(SimpleNamespace(name=need.name), None, "ingredient")
            return n * one if one and one >= 50 else None
        return None


class Stock:
    """What's in the fridge, looked up by food. Used-up items don't count, nor (unless asked) expired ones."""

    def __init__(self, session: Session, user: User, day: date, expired: bool = False, shared: bool = True):
        self.lots: dict[frozenset[str], list[Lot]] = {}
        self.soon: set[frozenset[str]] = set()
        mine = items_for(session, user)
        for i in mine:
            if i.quantity > 0 and (expired or not (i.expires_on and i.expires_on < day)):
                self._add(i.name, Lot(amount(i.quantity, i.unit), i.expires_on, i), day)
        if shared:
            own = {i.name.casefold() for i in mine}
            for i in session.exec(select(HouseholdItem).join(HouseholdMember, HouseholdMember.household_id == HouseholdItem.household_id)
                                  .where(HouseholdMember.user_id == user.id, HouseholdItem.kind == "fridge", HouseholdItem.checked == False)):  # noqa: E712
                # Sharing copies your own items there: don't count them twice.
                if i.name.casefold() not in own and not (i.due_on and i.due_on < day):
                    self._add(i.name, Lot(None, i.due_on), day)
        # The first to expire is used first; what already has, last.
        for lots in self.lots.values():
            lots.sort(key=lambda x: (x.expires is not None and x.expires < day, x.expires or date.max))

    def _add(self, name: str, lot: Lot, day: date) -> None:
        if not (key := core(name)):
            return
        self.lots.setdefault(key, []).append(lot)
        if lot.expires and lot.expires <= day + timedelta(days=SOON):
            self.soon.add(key)

    def __contains__(self, key: frozenset[str]) -> bool:
        return key in self.lots

    def cover(self, need: Need) -> float | None:
        """How much of the need is in: 0 for none, 1 for all of it, None when there's some but no telling."""
        shares = [lot.share(need) for lot in self.lots.get(core(need.name), [])]
        known = sum(s for s in shares if s is not None)
        if known >= ENOUGH:
            return 1.0
        return None if None in shares else known

    def draw(self, need: Need) -> list[tuple[InventoryItem | None, float]]:
        """Take the need out. Returns (item, how much of it in the item's own unit)."""
        left, out = 1.0, []
        for lot in self.lots.get(core(need.name), []):
            share = lot.share(need)
            if not share or left <= 1e-9:
                continue
            part = min(1.0, left / share)
            if part > 0.98:
                part = 1.0  # not worth keeping 5 g on the list
            left -= min(left, share)
            if lot.item:
                out.append((lot.item, lot.item.quantity * part))
            lot.much = Amount(lot.much.value * (1 - part), lot.much.kind)
        return out


# --- cooking a planned meal

def settle(session: Session, user: User, entry: PlanEntry) -> None:
    """Bring the fridge in line with a meal that was logged, changed or un-logged.

    What a meal took is kept on it, so undoing the log puts exactly that back.
    """
    from .prep import Kitchen, factor
    recipe = session.get(Recipe, entry.recipe_id) if entry.recipe_id and not entry.leftover_of else None
    if recipe is None or recipe.is_prep:
        return
    times = round(factor(entry, recipe, Kitchen(session, user, [recipe])), 4) if entry.status else None
    if times == (entry.took or {}).get("times"):
        return
    give_back(session, user, entry)
    if times is not None:
        take(session, user, entry, times)
    session.add(entry)


def take(session: Session, user: User, entry: PlanEntry, times: float) -> None:
    from .routes.grocery import needs_of
    # Your own items only: the shared fridge has no amounts to take from.
    stock = Stock(session, user, entry.day or date.today(), expired=True, shared=False)
    items = []
    for need in needs_of(session, user, [entry]).values():
        for item, quantity in stock.draw(need):
            items.append({"id": item.id, "name": item.name, "quantity": round(quantity, 3), "unit": item.unit,
                          "stocked_on": item.stocked_on.isoformat(), "reorder_at": item.reorder_at,
                          "expires_on": item.expires_on.isoformat() if item.expires_on else None})
            item.quantity = max(0.0, round(item.quantity - quantity, 3))
            # Used up: gone, unless it's something you always want in (then it's running low).
            if item.quantity == 0 and not item.reorder_at:
                session.delete(item)
            else:
                session.add(item)
    entry.took = {"times": times, "items": items}


def give_back(session: Session, user: User, entry: PlanEntry) -> None:
    for t in (entry.took or {}).get("items", []):
        item = session.get(InventoryItem, t["id"])
        # The number may belong to another item by now, or this one may be counted another way.
        if item and item.owner_id == user.id and same_food(item.name, t["name"]) and item.unit == t["unit"]:
            item.quantity = round(item.quantity + t["quantity"], 3)
        else:
            item = InventoryItem(owner_id=user.id, name=t["name"], quantity=t["quantity"], unit=t["unit"], reorder_at=t["reorder_at"],
                                 stocked_on=date.fromisoformat(t["stocked_on"]),
                                 expires_on=date.fromisoformat(t["expires_on"]) if t["expires_on"] else None)
        session.add(item)
    entry.took = None


def took_text(entry: PlanEntry) -> list[str]:
    """What the meal took out, to show: "200 g Paneer"."""
    return [f"{amount(t['quantity'], t['unit']).text()} {t['name']}" for t in (entry.took or {}).get("items", [])]
