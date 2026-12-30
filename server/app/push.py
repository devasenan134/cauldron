"""Kitchen notifications in the browser while the website is closed (web push).

Once a day, in the morning where you are, each browser that asked gets woken if there's something to
buy, use up or cook. The push itself is empty: the browser's push service (Google, Mozilla, Apple or
Microsoft) only learns that something happened. The site's service worker (web/public/sw.js) then asks
this server what to show, with the sign-in cookie that browser has.
"""
import base64
import json
import logging
import os
import threading
import time
from datetime import date, datetime, timedelta, timezone
from urllib.parse import urlsplit
from zoneinfo import ZoneInfo

import httpx
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import decode_dss_signature
from sqlmodel import Field, Session, SQLModel, select

from .db import DB_PATH, engine
from .models import AuthSession, PlanEntry, Recipe, User, now

log = logging.getLogger("cauldron.push")

KEY_FILE = DB_PATH.parent / "push-key.pem"
# Push services want to know who to write to when something's wrong with the pushes.
CONTACT = os.environ.get("CAULDRON_PUSH_CONTACT") or "https://github.com/devasenan134/cauldron"
FROM_HOUR, UNTIL_HOUR = 9, 21  # local time
EVERY = 15 * 60
SOON = 3  # days
# The browsers' own push services. The address comes from the browser, so nothing else is ever called.
SERVICES = ("fcm.googleapis.com", "push.services.mozilla.com", "push.apple.com", "notify.windows.com")


class PushSubscription(SQLModel, table=True):
    id: int | None = Field(default=None, primary_key=True)
    user_id: int = Field(foreign_key="user.id", index=True, ondelete="CASCADE")
    # Signing out in that browser ends it.
    session_id: int = Field(foreign_key="authsession.id", index=True, ondelete="CASCADE")
    endpoint: str = Field(unique=True)
    tz: str = "UTC"
    utc_offset: int = 0  # minutes, for when the server doesn't know the time zone's name
    sent_on: date | None = None  # the local day of the last one: one a day
    created_at: datetime = Field(default_factory=now)


def allowed(endpoint: str) -> bool:
    try:
        url = urlsplit(endpoint)
        host, port = (url.hostname or "").lower(), url.port
    except ValueError:
        return False
    return url.scheme == "https" and port in (None, 443) and not url.username and any(host == s or host.endswith("." + s) for s in SERVICES)


# --- who we are to the push services (VAPID, RFC 8292)

def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


_key_lock = threading.Lock()


def key() -> ec.EllipticCurvePrivateKey:
    """This server's key, made the first time. Browsers only take pushes signed with the one they subscribed to."""
    with _key_lock:
        if not KEY_FILE.is_file():
            pem = ec.generate_private_key(ec.SECP256R1()).private_bytes(
                serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
            tmp = KEY_FILE.with_suffix(".tmp")
            with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "wb") as f:
                f.write(pem)
            tmp.replace(KEY_FILE)
        return serialization.load_pem_private_key(KEY_FILE.read_bytes(), None)


def public_key() -> str:
    return _b64(key().public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint))


def authorization(endpoint: str) -> str:
    url = urlsplit(endpoint)
    claims = {"aud": f"{url.scheme}://{url.netloc}", "exp": int(time.time()) + 12 * 3600, "sub": CONTACT}
    body = ".".join(_b64(json.dumps(part, separators=(",", ":")).encode()) for part in ({"typ": "JWT", "alg": "ES256"}, claims))
    r, s = decode_dss_signature(key().sign(body.encode(), ec.ECDSA(hashes.SHA256())))
    return f"vapid t={body}.{_b64(r.to_bytes(32) + s.to_bytes(32))}, k={public_key()}"


def send(endpoint: str) -> int | None:
    """Wake that browser. Returns the push service's answer, None if it couldn't be reached."""
    if not allowed(endpoint):
        return 410
    try:
        # TTL: a computer that's off until the evening still gets it. Topic: a newer one replaces it.
        return httpx.post(endpoint, timeout=15, follow_redirects=False, headers={
            "Authorization": authorization(endpoint), "TTL": "43200", "Urgency": "normal", "Topic": "kitchen"}).status_code
    except httpx.HTTPError as e:
        log.warning("push service unreachable: %s", type(e).__name__)
        return None


# --- what to say

def names(items: list[str], most: int = 5) -> str:
    return ", ".join(items[:most]) + (f" and {len(items) - most} more" if len(items) > most else "")


def message(session: Session, user: User, day: date) -> dict | None:
    """The day's notification: what to buy, what to use up, what's planned. None when there's nothing."""
    from .routes.inventory import items_for
    from .routes.shopping import alerts_for
    shopping = alerts_for(session, user, day, SOON)
    buy = [n.name for n in shopping.needs] + shopping.low
    soon = sorted((i for i in items_for(session, user) if i.quantity > 0 and i.expires_on and i.expires_on <= day + timedelta(days=SOON)),
                  key=lambda i: i.expires_on)
    use = [i.name + (" (expired)" if i.expires_on < day else " (today)" if i.expires_on == day else "") for i in soon]
    cook = list(session.exec(select(Recipe.title).join(PlanEntry, PlanEntry.recipe_id == Recipe.id).where(
        PlanEntry.owner_id == user.id, PlanEntry.day == day, PlanEntry.status == None, Recipe.is_prep == False)  # noqa: E711, E712
        .order_by(PlanEntry.position)))
    lines = [f"{label}: {names(items)}." for label, items in (("Buy", buy), ("Use soon", use), ("Today", cook)) if items]
    if not lines:
        return None
    title = f"{len(buy)} {'thing' if len(buy) == 1 else 'things'} to buy" if buy else "Use soon" if use else "On today's plan"
    # The title already says what the only line is about.
    body = "\n".join(lines) if len(lines) > 1 else lines[0].split(": ", 1)[1]
    return {"title": title, "body": body, "url": "/grocery" if buy else "/fridge" if use else "/"}


# --- when

def local_time(sub: PushSubscription, at: datetime) -> datetime:
    try:
        return at.astimezone(ZoneInfo(sub.tz))
    except (KeyError, ValueError, OSError):
        return at.astimezone(timezone(timedelta(minutes=sub.utc_offset)))


def send_due(session: Session, at: datetime | None = None) -> int:
    """Push to every browser whose morning it is and hasn't had today's. Returns how many were sent."""
    at = at or now()
    sent = 0
    for sub in session.exec(select(PushSubscription)).all():
        local = local_time(sub, at)
        if sub.sent_on == local.date() or not FROM_HOUR <= local.hour < UNTIL_HOUR:
            continue
        login, user = session.get(AuthSession, sub.session_id), session.get(User, sub.user_id)
        if login is None or user is None or login.expires_at.replace(tzinfo=timezone.utc) < at:
            session.delete(sub)
            session.commit()
            continue
        if message(session, user, local.date()) is None:
            continue  # maybe later today
        status = send(sub.endpoint)
        if status in (404, 410):  # that browser unsubscribed or is gone
            session.delete(sub)
        elif status is None or status == 429 or status >= 500:
            continue  # their trouble: try again next time round
        else:
            if status >= 400:
                log.warning("push refused (%s) by %s", status, urlsplit(sub.endpoint).hostname)
            sub.sent_on = local.date()
            session.add(sub)
            sent += status < 400
        session.commit()
    return sent


def run_forever() -> None:
    while True:
        try:
            with Session(engine) as session:
                send_due(session)
        except Exception:  # noqa: BLE001 — a bad day for one must not end it for everyone
            log.exception("kitchen notifications failed")
        time.sleep(EVERY)
