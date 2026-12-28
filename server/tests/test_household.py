import unittest
from unittest.mock import patch

from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import event
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine, select

from app import users
from app.db import get_session
from app.deps import current_user
from app.models import User
from app.routes.household import router


class HouseholdTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        @event.listens_for(self.engine, "connect")
        def foreign_keys(conn, _):
            conn.execute("PRAGMA foreign_keys=ON")
        SQLModel.metadata.create_all(self.engine)
        with Session(self.engine) as session:
            for email in ("owner@example.com", "partner@example.com", "other@example.com"):
                session.add(User(email=email, name=email.split("@")[0]))
            session.commit()
        self.uid = 1
        app = FastAPI()
        app.include_router(router)
        def session_override():
            with Session(self.engine) as session:
                yield session
        def user_override():
            with Session(self.engine) as session:
                return session.get(User, self.uid)
        app.dependency_overrides[get_session] = session_override
        app.dependency_overrides[current_user] = user_override
        self.client = TestClient(app)

    def tearDown(self):
        self.client.close()
        self.engine.dispose()

    def test_invite_isolation_revision_and_removal(self):
        self.assertEqual(self.client.post("/household").status_code, 200)
        invited = self.client.post("/household/invitations", json={"email": "partner@example.com"}).json()
        invite = invited["household"]["pending"][0]["id"]
        self.uid = 3
        self.assertIsNone(self.client.get("/household").json()["household"])
        self.assertEqual(self.client.post(f"/household/invitations/{invite}/accept").status_code, 404)
        self.assertEqual(self.client.post("/household/items", json={"kind": "grocery", "name": "Milk"}).status_code, 404)
        self.uid = 2
        self.assertEqual(self.client.post(f"/household/invitations/{invite}/accept").status_code, 200)
        self.assertEqual(self.client.post("/household/invitations", json={"email": "other@example.com"}).status_code, 403)
        item = self.client.post("/household/items", json={"kind": "fridge", "name": "Milk"}).json()
        body = {"kind": "fridge", "name": "Oat milk", "revision": item["revision"]}
        self.assertEqual(self.client.put(f'/household/items/{item["id"]}', json=body).status_code, 200)
        self.assertEqual(self.client.put(f'/household/items/{item["id"]}', json=body).status_code, 409)
        self.uid = 1
        self.assertEqual(self.client.get("/household").json()["household"]["items"][0]["name"], "Oat milk")
        self.assertEqual(self.client.delete("/household/members/2").status_code, 200)
        self.uid = 2
        self.assertIsNone(self.client.get("/household").json()["household"])
        self.assertEqual(self.client.delete(f'/household/items/{item["id"]}?revision=2').status_code, 404)
        self.uid = 1
        self.assertEqual(self.client.delete("/household").status_code, 200)
        with Session(self.engine) as session:
            from app.household_models import HouseholdItem
            self.assertEqual(len(session.exec(select(HouseholdItem)).all()), 0)

    def test_copy_only_own_lists_and_do_not_duplicate(self):
        from app.models import GroceryItem
        from app.routes.inventory import InventoryItem
        with Session(self.engine) as session:
            session.add(GroceryItem(owner_id=1, name="Rice"))
            session.add(GroceryItem(owner_id=2, name="Private apples"))
            session.add(InventoryItem(owner_id=1, name="Milk", quantity=2))
            session.commit()
        self.client.post("/household")
        self.assertEqual(self.client.post("/household/import-personal").json()["copied"], 2)
        self.assertEqual(self.client.post("/household/import-personal").json()["copied"], 0)
        items = self.client.get("/household").json()["household"]["items"]
        self.assertEqual({i["name"] for i in items}, {"Rice", "Milk"})
        self.assertTrue(all("source_key" not in i for i in items))

    def test_invited_signin_respects_blocklist(self):
        self.client.post("/household")
        self.client.post("/household/invitations", json={"email": "partner@example.com"})
        with Session(self.engine) as session, patch.object(users, "SIGNUP", "invite"), \
             patch.object(users, "allowed_emails", return_value=set()), patch.object(users, "blocked_emails", return_value=set()):
            self.assertTrue(users.may_sign_in("partner@example.com", session))
            self.assertFalse(users.may_sign_in("other@example.com", session))
            with patch.object(users, "blocked_emails", return_value={"partner@example.com"}):
                self.assertFalse(users.may_sign_in("partner@example.com", session))
