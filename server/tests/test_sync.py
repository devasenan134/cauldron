import unittest
from datetime import date

from fastapi.testclient import TestClient
from sqlalchemy import event
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine, select

from app.account import delete_account
from app.db import get_session
from app.deps import current_user
from app.main import app
from app.models import Ingredient, Recipe, User
from app.sync import SyncVersion, install_triggers


class SyncTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)

        @event.listens_for(self.engine, "connect")
        def foreign_keys(conn, _):
            conn.execute("PRAGMA foreign_keys=ON")

        SQLModel.metadata.create_all(self.engine)
        install_triggers(self.engine)
        install_triggers(self.engine)  # every start does this again
        with Session(self.engine) as session:
            for name in ("one", "two"):
                session.add(User(email=f"{name}@example.com", name=name))
            session.commit()
        self.uid = 1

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
        app.dependency_overrides.clear()
        self.engine.dispose()

    def areas(self, uid=1):
        before, self.uid = self.uid, uid
        try:
            return self.client.get("/api/sync").json()["areas"]
        finally:
            self.uid = before

    def changed(self, action, uid=1):
        """The areas uid sees change when action runs."""
        before = self.areas(uid)
        result = action()
        self.assertLess(result.status_code, 300, result.text)
        after = self.areas(uid)
        return {a for a in after if after[a] != before[a]}

    def test_each_change_moves_its_own_area_only(self):
        c = self.client
        self.assertEqual(self.changed(lambda: c.get("/api/grocery")), set())
        self.assertEqual(self.changed(lambda: c.post("/api/grocery", json={"name": "Rice"})), {"grocery"})
        self.assertEqual(self.changed(lambda: c.patch("/api/grocery/1", json={"checked": True})), {"grocery"})
        self.assertEqual(self.changed(lambda: c.delete("/api/grocery")), {"grocery"})  # a bulk delete
        self.assertEqual(self.changed(lambda: c.post("/api/inventory", json={"name": "Milk"})), {"inventory"})
        self.assertEqual(self.changed(lambda: c.post("/api/plan", json={"day": str(date.today()), "title": "Soup"})), {"plan"})
        self.assertEqual(self.changed(lambda: c.patch("/api/auth/me", json={"kcal_goal": 1900})), {"account"})
        self.assertEqual(self.changed(lambda: c.post("/api/folders", json={"name": "Weeknight"})), {"catalog"})

    def test_other_peoples_changes_are_not_yours(self):
        self.assertEqual(self.changed(lambda: self.client.post("/api/grocery", json={"name": "Rice"}), uid=2), set())

    def test_cascades_count(self):
        with Session(self.engine) as session:
            recipe = Recipe(owner_id=1, title="Dal", slug="dal")
            session.add(recipe)
            session.commit()
            session.add(Ingredient(recipe_id=recipe.id, position=0, name="Lentils"))
            session.commit()
        self.client.post("/api/plan", json={"day": str(date.today()), "recipe_id": 1})
        self.assertEqual(self.changed(lambda: self.client.delete("/api/recipes/1")), {"recipes", "plan"})

    def test_household_reaches_members_until_they_leave(self):
        c = self.client
        c.post("/api/household")
        self.assertEqual(self.changed(lambda: c.post("/api/household/invitations", json={"email": "two@example.com"}), uid=2), {"household"})
        self.uid = 2
        self.assertEqual(self.changed(lambda: c.post("/api/household/invitations/1/accept"), uid=1), {"household"})
        self.uid = 1
        self.assertEqual(self.changed(lambda: c.post("/api/household/items", json={"kind": "grocery", "name": "Milk"}), uid=2), {"household"})
        # (recipes too: the ones the household shared are gone)
        self.assertEqual(self.changed(lambda: c.delete("/api/household/members/2"), uid=2), {"household", "recipes"})
        self.assertEqual(self.changed(lambda: c.post("/api/household/items", json={"kind": "grocery", "name": "Eggs"}), uid=2), set())

    def test_deleting_an_account_leaves_no_versions(self):
        self.uid = 2
        self.client.post("/api/grocery", json={"name": "Rice"})
        with Session(self.engine) as session:
            delete_account(session, session.get(User, 2))
            self.assertEqual(session.exec(select(SyncVersion).where(SyncVersion.scope == "u:2")).all(), [])


if __name__ == "__main__":
    unittest.main()
