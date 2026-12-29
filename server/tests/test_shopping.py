import unittest
from datetime import date, timedelta

from fastapi.testclient import TestClient
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine

from app.db import get_session
from app.deps import current_user
from app.household_models import Household, HouseholdItem, HouseholdMember
from app.main import app
from app.models import Ingredient, PlanEntry, Recipe, User

TODAY = date(2026, 12, 29)


class ShoppingTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        SQLModel.metadata.create_all(self.engine)
        with Session(self.engine, expire_on_commit=False) as s:
            self.user, self.other = User(email="a@example.com", name="A"), User(email="b@example.com", name="B")
            s.add_all([self.user, self.other])
            s.commit()
            self.soup = self.recipe(s, "Tomato soup", [("Ripe tomatoes", 500, None), ("Onion", None, 2), ("Salt", 5, None), ("Ground cumin", 2, None), ("Basil", 5, None, "for garnish")])
            self.curry = self.recipe(s, "Paneer curry", [("Paneer", 200, None), ("tomato", 250, None), ("Coconut milk", 100, None)])
            self.secret = self.recipe(s, "Not yours", [("Tomato", 100, None)], self.other)

        def session_override():
            with Session(self.engine) as session:
                yield session

        app.dependency_overrides[get_session] = session_override
        app.dependency_overrides[current_user] = lambda: self.user
        self.client = TestClient(app)

    def recipe(self, s, title, lines, owner=None):
        r = Recipe(owner_id=(owner or self.user).id, title=title, slug=title, servings=2)
        s.add(r)
        s.commit()
        for n, (name, grams, count, *note) in enumerate(lines):
            s.add(Ingredient(recipe_id=r.id, position=n, name=name, grams=grams or 100, grams_source="given" if grams else "portion",
                             amount=count, label=str(count or f"{grams} g"), note=note[0] if note else "", aisle="Produce"))
        s.commit()
        return r.id

    def tearDown(self):
        self.client.close()
        app.dependency_overrides.clear()
        self.engine.dispose()

    def stock(self, name, quantity=1, unit="", **more):
        r = self.client.post("/api/inventory", json={"name": name, "quantity": quantity, "unit": unit, "stocked_on": "2026-12-01", **more})
        self.assertEqual(r.status_code, 200, r.text)

    def plan(self, recipe, days=1, **more):
        with Session(self.engine) as s:
            s.add(PlanEntry(owner_id=self.user.id, recipe_id=recipe, day=TODAY + timedelta(days=days), servings=2, **more))
            s.commit()

    def alerts(self):
        r = self.client.get(f"/api/shopping/alerts?day={TODAY}&days=3")
        self.assertEqual(r.status_code, 200, r.text)
        return r.json()

    def ideas(self):
        return self.client.get(f"/api/inventory/suggestions/cook?day={TODAY}").json()

    def test_what_can_i_cook(self):
        self.assertEqual(self.ideas(), [])
        self.stock("Tomatoes", 6, expires_on=str(TODAY + timedelta(days=1)))
        self.stock("Red onions", 3)
        soup, curry = self.ideas()
        self.assertEqual((soup["title"], soup["have"], soup["missing"], soup["use_soon"]),
                         ("Tomato soup", ["Ripe tomatoes", "Onion"], [], ["Ripe tomatoes"]))
        self.assertEqual((curry["title"], curry["missing"]), ("Paneer curry", ["Paneer", "Coconut milk"]))

    def test_expired_and_used_up_dont_count(self):
        self.stock("Tomatoes", 6, expires_on=str(TODAY - timedelta(days=1)))
        self.stock("Onion", 0)
        self.assertEqual(self.ideas(), [])

    def test_shared_fridge_counts(self):
        with Session(self.engine) as s:
            s.add(Household(id=1, owner_id=self.other.id))
            s.commit()
            s.add(HouseholdMember(household_id=1, user_id=self.user.id))
            s.add(HouseholdItem(household_id=1, kind="fridge", name="Paneer"))
            s.add(HouseholdItem(household_id=1, kind="grocery", name="Onion"))
            s.commit()
        self.assertEqual([i["title"] for i in self.ideas()], ["Paneer curry"])

    def test_alerts_follow_the_plan(self):
        self.assertEqual(self.alerts()["needs"], [])
        self.plan(self.soup)
        self.plan(self.curry, days=2)
        self.plan(self.curry, days=9)  # too far off
        self.plan(self.curry, days=1, status="eaten")
        self.stock("Tomatoes", 300, "g")
        a = self.alerts()
        self.assertEqual((a["meals"], a["first_day"]), (2, "2026-12-30"))
        needs = {n["name"]: n for n in a["needs"]}
        self.assertEqual(a["cupboard"], ["Ground cumin"])
        self.assertEqual(set(needs), {"Ripe tomatoes", "Onion", "Basil", "Paneer", "Coconut milk"})
        self.assertEqual((needs["Ripe tomatoes"]["amount"], needs["Ripe tomatoes"]["in_fridge"]), ("750 g", "300 g"))
        self.assertEqual(needs["Ripe tomatoes"]["meals"], ["Tomato soup", "Paneer curry"])
        self.stock("Tomato", 0.5, "kg")
        self.assertNotIn("Ripe tomatoes", {n["name"] for n in self.alerts()["needs"]})

    def test_add_buy_and_stock(self):
        self.plan(self.curry)
        self.stock("Milk", 1, "l", reorder_at=1)
        self.assertEqual(self.alerts()["low"], ["Milk"])
        after = self.client.post("/api/shopping/alerts/add", json={"day": str(TODAY), "days": 3}).json()
        self.assertTrue(all(n["on_list"] for n in after["needs"]))
        self.assertEqual(after["low"], [])
        again = self.client.post("/api/shopping/alerts/add", json={"day": str(TODAY), "days": 3})
        self.assertEqual(again.status_code, 200)
        groceries = self.client.get("/api/grocery").json()
        self.assertEqual(sorted(g["name"] for g in groceries), ["Coconut milk", "Milk", "Paneer", "tomato"])
        for g in groceries:
            self.client.patch(f"/api/grocery/{g['id']}", json={"checked": True})
        self.assertEqual(self.alerts()["needs"], [])  # in the cart counts as bought
        self.assertEqual(self.client.post("/api/grocery/to-fridge", json={"day": str(TODAY)}).json(), {"moved": 4})
        self.assertEqual(self.client.get("/api/grocery").json(), [])
        fridge = {i["name"]: (i["quantity"], i["unit"]) for i in self.client.get("/api/inventory").json()}
        self.assertEqual(fridge["Paneer"], (200, "g"))
        self.assertEqual(self.alerts()["needs"], [])

    def test_to_fridge_tops_up_and_keeps_to_yourself(self):
        self.stock("Rice", 1, "kg")
        mine = self.client.post("/api/grocery", json={"name": "rice", "amount": "500 g"}).json()["id"]
        left = self.client.post("/api/grocery", json={"name": "Soap"}).json()["id"]
        app.dependency_overrides[current_user] = lambda: self.other
        self.assertEqual(self.client.post("/api/grocery/to-fridge", json={"ids": [mine]}).json(), {"moved": 0})
        app.dependency_overrides[current_user] = lambda: self.user
        self.assertEqual(self.client.post("/api/grocery/to-fridge", json={"ids": [mine]}).json(), {"moved": 1})
        self.assertEqual([(i["quantity"], i["unit"]) for i in self.client.get("/api/inventory").json()], [(1.5, "kg")])
        self.assertEqual([g["id"] for g in self.client.get("/api/grocery").json()], [left])


if __name__ == "__main__":
    unittest.main()
