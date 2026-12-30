from datetime import date

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy.exc import IntegrityError
from sqlmodel import Field, Session, SQLModel, select

from .. import push
from ..auth import _hash
from ..db import get_session
from ..deps import current_user, session_token
from ..models import AuthSession, User

router = APIRouter(prefix="/push", tags=["push"])
MOST = 10  # browsers per person


class SubscribeIn(SQLModel):
    endpoint: str = Field(max_length=2000)
    tz: str = Field(default="UTC", max_length=64)
    utc_offset: int = Field(default=0, ge=-14 * 60, le=14 * 60)


class EndpointIn(SQLModel):
    endpoint: str = Field(max_length=2000)


@router.get("/key")
def key():
    """What a browser needs to subscribe."""
    return {"key": push.public_key()}


@router.post("/subscribe")
def subscribe(body: SubscribeIn, session: Session = Depends(get_session), user: User = Depends(current_user),
              token: str | None = Depends(session_token)):
    if not push.allowed(body.endpoint):
        raise HTTPException(422, "That isn't a browser's push service")
    login = session.exec(select(AuthSession).where(AuthSession.token_hash == _hash(token or ""), AuthSession.user_id == user.id)).first()
    if login is None:
        raise HTTPException(401, "sign in required")
    sub = session.exec(select(push.PushSubscription).where(push.PushSubscription.endpoint == body.endpoint)).first()
    if sub is None or sub.user_id != user.id:
        if len(session.exec(select(push.PushSubscription.id).where(push.PushSubscription.user_id == user.id)).all()) >= MOST:
            raise HTTPException(429, "That's a lot of browsers. Turn notifications off in one first.")
        if sub:  # someone else used this browser before: it's yours now
            session.delete(sub)
            session.flush()
        sub = push.PushSubscription(user_id=user.id, session_id=login.id, endpoint=body.endpoint)
    sub.session_id, sub.tz, sub.utc_offset = login.id, body.tz, body.utc_offset
    session.add(sub)
    try:
        session.commit()
    except IntegrityError:  # two tabs at once: the other one has just saved this browser
        session.rollback()
        saved = session.exec(select(push.PushSubscription).where(push.PushSubscription.endpoint == body.endpoint)).first()
        if saved is None or saved.user_id != user.id:
            raise HTTPException(409, "Try again") from None
    return {"ok": True}


@router.post("/unsubscribe")
def unsubscribe(body: EndpointIn, session: Session = Depends(get_session), user: User = Depends(current_user)):
    sub = session.exec(select(push.PushSubscription).where(push.PushSubscription.endpoint == body.endpoint)).first()
    if sub and sub.user_id == user.id:
        session.delete(sub)
        session.commit()
    return {"ok": True}


@router.get("/message")
def message(day: date | None = None, session: Session = Depends(get_session), user: User = Depends(current_user)):
    """What the notification says; null when there's nothing to say any more."""
    return push.message(session, user, day or date.today())
