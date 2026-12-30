import base64
import json
import os
import tempfile
import unittest
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature
from fastapi.testclient import TestClient
from sqlalchemy import event
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine, select

from app import account, push
from app.auth import _hash, sign_out
from app.db import get_session
from app.main import app
from app.models import AuthSession, Ingredient, PlanEntry, Recipe, User
from app.push import PushSubscription
from app.routes.inventory import InventoryItem

DAY = date(2026, 12, 30)
FCM = "https://fcm.googleapis.com/fcm/send/abc"


def unb64(text):
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


class PushTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        event.listen(self.engine, "connect", lambda c, _: c.execute("PRAGMA foreign_keys=ON"))
        SQLModel.metadata.create_all(self.engine)
        self.dir = tempfile.TemporaryDirectory()
        for p in (patch.object(push, "KEY_FILE", Path(self.dir.name) / "push-key.pem"), patch.dict(os.environ, {"CAULDRON_BLOCKED_EMAILS": ""}),
                  patch("app.auth.may_sign_in", return_value=True)):
            p.start()
            self.addCleanup(p.stop)
        with Session(self.engine) as s:
            for n, who in enumerate(("a", "b"), 1):
                s.add(User(id=n, email=f"{who}@example.com"))
                s.commit()
                s.add(AuthSession(user_id=n, token_hash=_hash(who), expires_at=datetime(2099, 1, 1, tzinfo=timezone.utc)))
            s.commit()

        def session_override():
            with Session(self.engine) as session:
                yield session
        app.dependency_overrides[get_session] = session_override
        self.client = TestClient(app)

    def tearDown(self):
        self.client.close()
        app.dependency_overrides.clear()
        self.engine.dispose()
        self.dir.cleanup()

    def call(self, method, path, who="a", **kw):
        return self.client.request(method, f"/api/push{path}", headers={"Authorization": f"Bearer {who}"} if who else {}, **kw)

    def subscribe(self, who="a", endpoint=FCM, **more):
        return self.call("POST", "/subscribe", who, json={"endpoint": endpoint, "tz": "UTC", **more}).status_code

    def subs(self):
        with Session(self.engine) as s:
            return [(x.user_id, x.endpoint, x.sent_on) for x in s.exec(select(PushSubscription))]

    def milk(self, user=1, days=1, **more):
        with Session(self.engine) as s:
            s.add(InventoryItem(owner_id=user, name="Milk", quantity=1, unit="L", stocked_on=DAY, expires_on=DAY + timedelta(days=days), **more))
            s.commit()

    def due(self, hour=10, day=DAY, status=201):
        with patch.object(push, "send", return_value=status) as send, Session(self.engine) as s:
            n = push.send_due(s, datetime(day.year, day.month, day.day, hour, tzinfo=timezone.utc))
        return n, [c.args[0] for c in send.call_args_list]

    def test_only_real_push_services(self):
        good = [FCM, "https://updates.push.services.mozilla.com/wpush/v2/x", "https://web.push.apple.com/x", "https://sg2p.notify.windows.com/w/?token=x"]
        bad = ["http://fcm.googleapis.com/x", "https://127.0.0.1/x", "https://evilfcm.googleapis.com.example.com/x", "https://xfcm.googleapis.com/",
               "https://fcm.googleapis.com:8443/x", "https://u@fcm.googleapis.com/x", "https://fcm.googleapis.com@example.com/", "file:///etc/passwd", "", "https://[bad"]
        self.assertEqual([push.allowed(u) for u in good + bad], [True] * len(good) + [False] * len(bad))
        self.assertEqual([self.subscribe(endpoint=u) for u in bad], [422] * len(bad))

    def test_signed_so_the_service_can_check_it(self):
        head = push.authorization(FCM)
        token, key = head.removeprefix("vapid t=").split(", k=")
        self.assertEqual(key, self.call("GET", "/key").json()["key"])
        signed, sig = token.rsplit(".", 1)
        raw = unb64(sig)
        public = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), unb64(key))
        public.verify(encode_dss_signature(int.from_bytes(raw[:32]), int.from_bytes(raw[32:])), signed.encode(), ec.ECDSA(hashes.SHA256()))
        claims = json.loads(unb64(signed.split(".")[1]))
        self.assertEqual(claims["aud"], "https://fcm.googleapis.com")
        self.assertLessEqual(claims["exp"] - datetime.now(timezone.utc).timestamp(), 24 * 3600)
        self.assertEqual(json.loads(unb64(signed.split(".")[0])), {"typ": "JWT", "alg": "ES256"})

    def test_message(self):
        self.assertIsNone(self.call("GET", f"/message?day={DAY}").json())
        self.milk()
        self.assertEqual(self.call("GET", f"/message?day={DAY}").json(), {"title": "Use soon", "body": "Milk.", "url": "/fridge"})
        with Session(self.engine) as s:
            s.add(Recipe(id=1, owner_id=1, title="Curry", slug="curry", servings=1))
            s.commit()
            s.add(Ingredient(recipe_id=1, position=0, name="Paneer", grams=100, grams_source="given"))
            s.add(PlanEntry(owner_id=1, recipe_id=1, day=DAY))
            s.commit()
        self.assertEqual(self.call("GET", f"/message?day={DAY}").json(),
                         {"title": "1 thing to buy", "body": "Buy: Paneer.\nUse soon: Milk.\nToday: Curry.", "url": "/grocery"})
        self.assertIsNone(self.call("GET", f"/message?day={DAY}", "b").json())
        self.assertEqual(self.call("GET", "/message", None).status_code, 401)

    def test_once_a_day_in_the_daytime(self):
        self.assertEqual((self.subscribe(), self.subscribe()), (200, 200))
        self.assertEqual(self.due(), (0, []))  # nothing to say
        self.milk()
        self.assertEqual([self.due(8), self.due(21)], [(0, [])] * 2)
        self.assertEqual([self.due(9), self.due(10)], [(1, [FCM]), (0, [])])
        self.assertEqual(self.due(9, DAY + timedelta(days=1)), (1, [FCM]))

    def test_local_time(self):
        self.subscribe(tz="Nowhere/Land", utc_offset=330)
        self.milk()
        self.assertEqual(self.due(3), (0, []))  # 8:30 there
        self.assertEqual(self.due(4), (1, [FCM]))

    def test_trouble(self):
        self.subscribe()
        self.milk()
        self.assertEqual([self.due(status=x)[0] for x in (None, 503, 429)], [0, 0, 0])
        self.assertEqual(self.due(status=403), (0, [FCM]))
        self.assertEqual(self.due(), (0, []))  # refused: not again today
        self.assertEqual(self.due(day=DAY + timedelta(days=1), status=410), (0, [FCM]))
        self.assertEqual(self.subs(), [])

    def test_ends_with_the_login(self):
        self.subscribe()
        self.subscribe("b", "https://web.push.apple.com/b")
        with Session(self.engine) as s:
            sign_out(s, "a")
        self.assertEqual([x[0] for x in self.subs()], [2])
        self.milk(2)
        with Session(self.engine) as s:
            s.get(AuthSession, 2).expires_at = datetime(2026, 1, 1, tzinfo=timezone.utc)
            s.commit()
        self.assertEqual(self.due(), (0, []))
        self.assertEqual(self.subs(), [])

    def test_whose_browser_it_is(self):
        self.subscribe()
        self.call("POST", "/unsubscribe", "b", json={"endpoint": FCM})
        self.assertEqual([x[0] for x in self.subs()], [1])
        self.subscribe("b")  # the same browser, another person
        self.assertEqual([x[0] for x in self.subs()], [2])
        self.call("POST", "/unsubscribe", "b", json={"endpoint": FCM})
        self.assertEqual(self.subs(), [])
        self.assertEqual([self.subscribe(endpoint=f"{FCM}{n}") for n in range(11)], [200] * 10 + [429])

    def test_two_tabs_at_once(self):
        first = Session.exec
        def exec_(s, q, *a, **k):  # the other tab saves it between this one's look and its save
            found = first(s, q, *a, **k)
            if "FROM pushsubscription" in str(q) and not exec_.done:
                exec_.done = True
                with Session(self.engine) as other:
                    other.add(PushSubscription(user_id=1, session_id=1, endpoint=FCM))
                    other.commit()
                return type("None_", (), {"first": lambda _: None})()
            return found
        exec_.done = False
        with patch.object(Session, "exec", exec_):
            # Signing in looks things up too; only the subscription's lookup is raced.
            self.assertEqual(self.subscribe(), 200)
        self.assertEqual(len(self.subs()), 1)

    def test_goes_with_the_account(self):
        self.subscribe()
        with Session(self.engine) as s:
            user = s.get(User, 1)
            self.assertEqual(len(account.export(s, user)["notification_browsers"]), 1)
            account.delete_account(s, user)
        self.assertEqual(self.subs(), [])


if __name__ == "__main__":
    unittest.main()
