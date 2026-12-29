"""Explicitly shared data. Personal recipes and account data stay separate."""
from datetime import date, datetime, timezone

from sqlalchemy import UniqueConstraint
from sqlmodel import Field, SQLModel


def timestamp() -> datetime:
    return datetime.now(timezone.utc)


class Household(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    owner_id: int = Field(foreign_key="user.id", unique=True)
    created_at: datetime = Field(default_factory=timestamp)


class HouseholdMember(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    household_id: int = Field(foreign_key="household.id", index=True, ondelete="CASCADE")
    user_id: int = Field(foreign_key="user.id", unique=True, ondelete="CASCADE")


class HouseholdInvite(SQLModel, table=True):
    __table_args__ = (UniqueConstraint("household_id", "email"),)
    id: int | None = Field(default=None, primary_key=True)
    household_id: int = Field(foreign_key="household.id", index=True, ondelete="CASCADE")
    email: str = Field(index=True)
    created_at: datetime = Field(default_factory=timestamp)


class HouseholdItem(SQLModel, table=True):
    __table_args__ = (UniqueConstraint("household_id", "source_key"),)
    id: int | None = Field(default=None, primary_key=True)
    household_id: int = Field(foreign_key="household.id", index=True, ondelete="CASCADE")
    kind: str
    name: str
    detail: str = ""
    due_on: date | None = None
    checked: bool = False
    revision: int = 1
    source_key: str | None = None
    added_by: int | None = Field(default=None, foreign_key="user.id", ondelete="SET NULL")
    updated_by: int | None = Field(default=None, foreign_key="user.id", ondelete="SET NULL")
    updated_at: datetime = Field(default_factory=timestamp)


class HouseholdRecipe(SQLModel, table=True):
    """A recipe its owner chose to show the household. Members can cook, plan and copy it, not change it."""
    __table_args__ = (UniqueConstraint("household_id", "recipe_id"),)
    id: int | None = Field(default=None, primary_key=True)
    household_id: int = Field(foreign_key="household.id", index=True, ondelete="CASCADE")
    recipe_id: int = Field(foreign_key="recipe.id", index=True, ondelete="CASCADE")
    shared_at: datetime = Field(default_factory=timestamp)
