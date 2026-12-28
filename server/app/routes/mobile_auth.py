import base64
import hashlib
import hmac
import secrets
from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends, HTTPException, Response
from pydantic import BaseModel, Field
from sqlalchemy import delete, func, update
from sqlmodel import Session, select

from ..auth import GOOGLE_CLIENT_ID, AuthError, sign_in, verify_google
from ..db import get_session
from ..mobile_auth import MobileLogin
from ..users import may_sign_in
from .auth import Me, me_out

router = APIRouter(prefix="/auth/mobile")
TOKEN_PATTERN = r"^[A-Za-z0-9_-]{43}$"


class StartIn(BaseModel):
    challenge: str = Field(pattern=TOKEN_PATTERN)


class CompleteIn(BaseModel):
    flow_id: str = Field(pattern=TOKEN_PATTERN)
    credential: str = Field(min_length=1, max_length=8192)


class ExchangeIn(BaseModel):
    flow_id: str = Field(pattern=TOKEN_PATTERN)
    code: str = Field(pattern=TOKEN_PATTERN)
    verifier: str = Field(pattern=TOKEN_PATTERN)


def digest(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def challenge_for(verifier: str) -> str:
    return base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")


def now() -> datetime:
    return datetime.now(timezone.utc)


def no_store(response: Response) -> None:
    response.headers["Cache-Control"] = "no-store"
    response.headers["Referrer-Policy"] = "no-referrer"


def pending(session: Session, flow_id: str) -> MobileLogin:
    row = session.exec(select(MobileLogin).where(
        MobileLogin.id == flow_id, MobileLogin.expires_at > now(),
        MobileLogin.completion_hash.is_(None),
    )).first()
    if row is None:
        raise HTTPException(410, "Sign-in expired. Start again in Cauldron.")
    return row


@router.post("/start")
def start(body: StartIn, response: Response, session: Session = Depends(get_session)):
    no_store(response)
    if not GOOGLE_CLIENT_ID:
        raise HTTPException(503, "Google sign-in is unavailable.")
    session.execute(delete(MobileLogin).where(MobileLogin.expires_at <= now()))
    count = session.execute(select(func.count()).select_from(MobileLogin)).scalar_one()
    if count >= 5000:
        session.rollback()
        raise HTTPException(503, "Please try sign-in again later.")
    row = MobileLogin(id=secrets.token_urlsafe(32), challenge=body.challenge,
                      nonce=secrets.token_urlsafe(32), expires_at=now() + timedelta(minutes=5))
    session.add(row)
    session.commit()
    return {"flow_id": row.id}


@router.get("/{flow_id}")
def details(flow_id: str, response: Response, session: Session = Depends(get_session)):
    no_store(response)
    row = pending(session, flow_id)
    return {"client_id": GOOGLE_CLIENT_ID, "nonce": row.nonce}


@router.post("/complete")
def complete(body: CompleteIn, response: Response, session: Session = Depends(get_session)):
    no_store(response)
    row = pending(session, body.flow_id)
    try:
        claims = verify_google(body.credential)
    except AuthError as exc:
        raise HTTPException(403, "Google could not verify this sign-in.") from exc
    nonce = claims.get("nonce")
    email = claims.get("email")
    if not isinstance(nonce, str) or not hmac.compare_digest(nonce.encode(), row.nonce.encode()) or not isinstance(email, str):
        raise HTTPException(403, "Google could not verify this sign-in.")
    email = email.lower()
    if not may_sign_in(email, session):
        raise HTTPException(403, "This account is not allowed to sign in.")
    code = secrets.token_urlsafe(32)
    result = session.execute(update(MobileLogin).where(
        MobileLogin.id == body.flow_id, MobileLogin.completion_hash.is_(None), MobileLogin.expires_at > now(),
    ).values(completion_hash=digest(code), email=email, name=str(claims.get("name") or "")[:256]))
    if result.rowcount != 1:
        session.rollback()
        raise HTTPException(410, "Sign-in expired. Start again in Cauldron.")
    session.commit()
    return {"code": code}


@router.post("/exchange", response_model=Me)
def exchange(body: ExchangeIn, response: Response, session: Session = Depends(get_session)):
    no_store(response)
    # Delete atomically so the same code cannot create two sessions.
    result = session.execute(delete(MobileLogin).where(
        MobileLogin.id == body.flow_id, MobileLogin.completion_hash == digest(body.code),
        MobileLogin.challenge == challenge_for(body.verifier), MobileLogin.expires_at > now(),
    ).returning(MobileLogin.email, MobileLogin.name)).first()
    if result is None or not result.email:
        session.rollback()
        raise HTTPException(400, "Sign-in expired or could not be verified. Start again in Cauldron.")
    try:
        user, token = sign_in(session, {"email": result.email, "name": result.name})
    except AuthError as exc:
        session.rollback()
        raise HTTPException(403, "This account is not allowed to sign in.") from exc
    return me_out(user).model_copy(update={"token": token})
