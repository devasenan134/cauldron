"""What changed, so every signed-in device can refresh itself.

Each area of someone's data (their plan, grocery list, recipes, ...) has a version that goes up with
every change. A device asks GET /api/sync every few seconds and reloads only the areas whose version
moved. The versions are kept by SQLite triggers, in the same transaction as the change itself: bulk
updates, cascading deletes and code that never heard of syncing are all counted.
"""
from sqlalchemy import Engine, text
from sqlmodel import Field, Session, SQLModel, select

from .household_models import HouseholdMember
from .models import User

# Areas that belong to one person. "household" is added for whatever home they're in.
AREAS = ("account", "recipes", "catalog", "foods", "plan", "grocery", "inventory")


class SyncVersion(SQLModel, table=True):
    """scope is "u:<user id>" or "h:<household id>"."""
    scope: str = Field(primary_key=True)
    area: str = Field(primary_key=True)
    version: int = 0


def _user(expr: str) -> str:
    return f"SELECT 'u:' || {expr} AS scope WHERE {expr} IS NOT NULL"


def _home(expr: str) -> str:
    return f"SELECT 'h:' || {expr} AS scope WHERE {expr} IS NOT NULL"


_RECIPE_OWNER = "SELECT 'u:' || owner_id AS scope FROM recipe WHERE id = {row}.recipe_id"

_SHARED = "SELECT 'h:' || household_id AS scope FROM householdrecipe WHERE recipe_id = "

# (table, area, query for the scopes a changed row belongs to; {row} is NEW or OLD)
WATCHED = [
    ("user", "account", _user("{row}.id")),
    ("recipe", "recipes", _user("{row}.owner_id")),
    ("ingredient", "recipes", _RECIPE_OWNER),
    ("step", "recipes", _RECIPE_OWNER),
    ("favorite", "catalog", _user("{row}.owner_id")),
    ("folder", "catalog", _user("{row}.owner_id")),
    ("folderrecipe", "catalog", "SELECT 'u:' || owner_id AS scope FROM folder WHERE id = {row}.folder_id"),
    ("food", "foods", _user("{row}.owner_id")),
    ("planentry", "plan", _user("{row}.owner_id")),
    ("groceryitem", "grocery", _user("{row}.owner_id")),
    ("grocerytemplate", "grocery", _user("{row}.owner_id")),
    ("inventoryitem", "inventory", _user("{row}.owner_id")),
    # Joining, leaving and being invited concern the person as well as the home.
    ("householditem", "household", _home("{row}.household_id")),
    ("householdmember", "household", _home("{row}.household_id")),
    ("householdmember", "household", _user("{row}.user_id")),
    ("householdinvite", "household", _home("{row}.household_id")),
    ("householdinvite", "household", "SELECT 'u:' || id AS scope FROM user WHERE email = {row}.email"),
    # Sharing a recipe, and then every change to it, reaches the rest of the household.
    ("householdrecipe", "household", _home("{row}.household_id")),
    ("householdrecipe", "recipes", _home("{row}.household_id")),
    ("recipe", "recipes", _SHARED + "{row}.id"),
    ("ingredient", "recipes", _SHARED + "{row}.recipe_id"),
    ("step", "recipes", _SHARED + "{row}.recipe_id"),
]


def install_triggers(engine: Engine) -> None:
    """(Re)create the triggers; run at every start, so a changed list takes effect."""
    with engine.begin() as conn:
        for name in conn.execute(text("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name GLOB 'sync_*'")).scalars().all():
            conn.execute(text(f'DROP TRIGGER "{name}"'))
        for n, (table, area, scopes) in enumerate(WATCHED):
            for event, row in (("INSERT", "NEW"), ("UPDATE", "NEW"), ("DELETE", "OLD")):
                # exec_driver_sql: the statement has colons of its own ('u:'), which text() would bind.
                conn.exec_driver_sql(
                    f'CREATE TRIGGER "sync_{n}_{table}_{event.lower()}" AFTER {event} ON "{table}" BEGIN '
                    f"INSERT INTO syncversion (scope, area, version) "
                    f"SELECT scope, '{area}', 1 FROM ({scopes.format(row=row)}) WHERE true "
                    f"ON CONFLICT (scope, area) DO UPDATE SET version = version + 1; END")


def versions(session: Session, user: User) -> dict[str, str]:
    """Area -> an opaque version. Only compare them for equality: joining another home changes its shape."""
    member = session.exec(select(HouseholdMember).where(HouseholdMember.user_id == user.id)).first()
    mine, home = f"u:{user.id}", f"h:{member.household_id}" if member else ""
    found = {(v.scope, v.area): v.version for v in session.exec(
        select(SyncVersion).where((SyncVersion.scope == mine) | (SyncVersion.scope == home)))}
    out = {area: str(found.get((mine, area), 0)) for area in AREAS}
    out["recipes"] += f".{home}.{found.get((home, 'recipes'), 0)}"
    out["household"] = f"{home}.{found.get((home, 'household'), 0)}.{found.get((mine, 'household'), 0)}"
    return out
