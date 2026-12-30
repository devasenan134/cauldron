from datetime import date, datetime, timezone

from sqlalchemy import JSON
from sqlmodel import Field, SQLModel


def now() -> datetime:
    return datetime.now(timezone.utc)


class User(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    email: str = Field(unique=True)
    name: str = ""
    kcal_goal: int = 2200  # daily calorie goal, shown on Home (app and website)
    theme: str = "system"  # system | light | dark, for the app and the website
    catalog_view: str = "grid"  # grid | list: how Profile → Catalog shows recipes
    created_at: datetime = Field(default_factory=now)


class RecipeBase(SQLModel):
    title: str
    slug: str = Field(index=True)
    source: str = "manual"  # manual | starter | cookwell | youtube | instagram | web | file
    source_url: str | None = None
    video_url: str | None = None
    image_url: str | None = None
    # Who took the photo, when it isn't yours: {"author", "license", "license_url", "source_url"}.
    image_credit: dict | None = Field(default=None, sa_type=JSON)
    author: str | None = None
    description: str = ""
    servings: float | None = None  # number used for per-serving maths
    yield_text: str | None = None  # as written, e.g. "3-4 burritos"
    total_minutes: int | None = None
    category: str | None = None
    cuisine: str | None = None
    tags: list[str] = Field(default_factory=list, sa_type=JSON)
    # Nutrition as published by the source, for the whole recipe.
    source_nutrition: dict | None = Field(default=None, sa_type=JSON)
    notes: str = ""
    # A prepped ingredient (cooked rice, pickled onions, a sauce): other recipes use it by weight,
    # and what you make goes in the fridge.
    is_prep: bool = False
    yield_grams: float | None = None  # what the whole recipe weighs when done; None = its ingredients' weight


class Recipe(RecipeBase, table=True):
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    # Your variation of another recipe (the original is kept as is).
    parent_id: int | None = Field(default=None, foreign_key="recipe.id", ondelete="SET NULL", index=True)
    # The recipe libraries (Settings → Recipe libraries, for the owner):
    hidden: bool = False  # taken out of its library: nobody sees it, but it's kept (and never added back)
    edited: bool = False  # a starter recipe changed in the app: rewriting from recipes.json leaves it alone
    library_from: str | None = None  # one of the owner's own recipes put in a library: its old source
    created_at: datetime = Field(default_factory=now)
    updated_at: datetime = Field(default_factory=now)


class Ingredient(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    recipe_id: int = Field(foreign_key="recipe.id", index=True, ondelete="CASCADE")
    position: int
    group: str | None = None  # component, e.g. "Sauce"
    name: str
    note: str = ""  # "thinly sliced"
    amount: float | None = None
    unit: str | None = None
    label: str = ""  # quantity as written, e.g. "4-6 cloves"
    grams: float | None = None  # weight used for nutrition
    # how grams was found: given | portion | parts | estimate | manual; None = not counted
    grams_source: str | None = None
    food_id: int | None = Field(default=None, foreign_key="food.id")
    # Made from a prepped-ingredient recipe instead of a food ("150 g cooked rice").
    prep_id: int | None = Field(default=None, foreign_key="recipe.id", ondelete="SET NULL")
    aisle: str | None = None


class Step(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    recipe_id: int = Field(foreign_key="recipe.id", index=True, ondelete="CASCADE")
    position: int
    title: str = ""
    text: str


class Food(SQLModel, table=True):
    """A food with nutrients per 100 g: USDA (FoodData Central), built in, or a user's.

    A user's food either stands alone (their own, e.g. a product off a label) or, with base_id,
    is their version of a shared food: it replaces that food in every recipe they see.
    """
    id: int | None = Field(default=None, primary_key=True)
    fdc_id: int | None = Field(default=None, unique=True)
    name: str = Field(index=True)
    source: str  # usda_foundation | usda_sr_legacy | custom | user
    owner_id: int | None = Field(default=None, foreign_key="user.id", index=True)  # None = shared
    base_id: int | None = Field(default=None, foreign_key="food.id", index=True)
    brand: str = ""
    notes: str = ""
    category: str | None = None
    kcal: float = 0
    protein: float = 0
    fat: float = 0
    carbs: float = 0
    fiber: float | None = None
    sugar: float | None = None
    sodium_mg: float | None = None
    # USDA household measures: [{"unit": "clove", "grams": 3.0}, ...] (per 1 unit)
    portions: list[dict] = Field(default_factory=list, sa_type=JSON)


class PlanEntry(SQLModel, table=True):
    """A meal on the planner. day=None means it waits in the queue."""
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    day: date | None = Field(default=None, index=True)
    position: int = 0  # order within the day (or the queue)
    recipe_id: int | None = Field(default=None, foreign_key="recipe.id", ondelete="CASCADE")
    title: str = ""  # for a custom meal or note with no recipe
    servings: float = 1  # portions eaten at this meal
    # Batch cooking: this meal cooks cook_portions (the grocery list buys for all of them);
    # what isn't eaten here goes in the fridge.
    cook_portions: float | None = None
    # A leftover meal: eats servings portions of the batch cooked by that entry.
    leftover_of: int | None = Field(default=None, foreign_key="planentry.id", ondelete="CASCADE", index=True)
    discarded: float = 0  # batch portions (or prep grams) thrown away
    # Cooking a prepped ingredient: grams made. Meals that use it draw on it, the rest is in the fridge.
    made_grams: float | None = None
    meal: str = "dinner"  # breakfast, lunch or dinner (the planner's panels)
    # Logged: "eaten", or "out" (ate out instead: what was planned goes to the fridge). None = not yet.
    status: str | None = None
    out_kcal: float | None = None  # a guess at what you ate out
    logged_at: datetime | None = None
    # What cooking it took out of the fridge, to put back if the log is undone: {"times", "items": [...]}.
    took: dict | None = Field(default=None, sa_type=JSON)
    # The app's name for this add: if the answer got lost, sending it again doesn't plan it twice.
    once: str | None = Field(default=None, index=True)
    created_at: datetime = Field(default_factory=now)


class GroceryItem(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    name: str
    amount: str = ""  # e.g. "5 cloves + 20 g"
    aisle: str = "Other"
    checked: bool = False
    manual: bool = False  # added by hand; kept when the list is regenerated
    sources: list[str] = Field(default_factory=list, sa_type=JSON)  # recipe titles
    created_at: datetime = Field(default_factory=now)


class AuthSession(SQLModel, table=True):
    """A signed-in browser. The cookie holds the token; only its hash is stored."""
    id: int | None = Field(default=None, primary_key=True)
    token_hash: str = Field(unique=True)
    user_id: int = Field(foreign_key="user.id", index=True, ondelete="CASCADE")
    created_at: datetime = Field(default_factory=now)
    expires_at: datetime


class Favorite(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    recipe_id: int = Field(foreign_key="recipe.id", index=True, ondelete="CASCADE")
    created_at: datetime = Field(default_factory=now)


class Folder(SQLModel, table=True):
    """A collection of recipes in your catalog ("Weeknight", "For guests")."""
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    name: str
    created_at: datetime = Field(default_factory=now)


class FolderRecipe(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    folder_id: int = Field(foreign_key="folder.id", index=True, ondelete="CASCADE")
    recipe_id: int = Field(foreign_key="recipe.id", index=True, ondelete="CASCADE")
    added_at: datetime = Field(default_factory=now)


class GroceryTemplate(SQLModel, table=True):
    """A saved grocery list ("Weekly basics") to add in one go."""
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", index=True)
    name: str
    items: list[dict] = Field(default_factory=list, sa_type=JSON)  # [{"name", "amount", "aisle"}]
    created_at: datetime = Field(default_factory=now)


class Feedback(SQLModel, table=True):
    """A bug report or feature request sent from Settings. The owner reads them there too."""
    id: int | None = Field(default=None, primary_key=True)
    user_id: int = Field(foreign_key="user.id", index=True)
    type: str = "bug"  # bug | feature
    title: str
    body: str = ""
    # Attached by the website or app: version, platform, and on Android the device and Android version.
    meta: dict = Field(default_factory=dict, sa_type=JSON)
    status: str = "open"  # open | done
    created_at: datetime = Field(default_factory=now)
