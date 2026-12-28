from datetime import datetime

from sqlmodel import Field, SQLModel


class MobileLogin(SQLModel, table=True):
    """A short-lived browser sign-in bound to a verifier held by the app."""

    id: str = Field(primary_key=True)
    challenge: str
    nonce: str
    expires_at: datetime = Field(index=True)
    completion_hash: str | None = None
    email: str | None = None
    name: str | None = None
