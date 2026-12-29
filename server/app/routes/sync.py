from fastapi import APIRouter, Depends
from sqlmodel import Session, SQLModel

from ..db import get_session
from ..deps import current_user
from ..models import User
from ..sync import versions

router = APIRouter(tags=["sync"])


class SyncOut(SQLModel):
    areas: dict[str, str]


@router.get("/sync", response_model=SyncOut)
def sync(session: Session = Depends(get_session), user: User = Depends(current_user)):
    """The version of each area of your data. When one moves, reload that area."""
    return SyncOut(areas=versions(session, user))
