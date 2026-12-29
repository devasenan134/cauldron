import unittest

import test_sync
from sqlmodel import Session, select

from app.account import delete_account
from app.household_models import HouseholdItem
from app.models import Food, Ingredient, Recipe, User


class HouseholdRecipesTest(unittest.TestCase):
    changed, areas, tearDown = test_sync.SyncTest.changed, test_sync.SyncTest.areas, test_sync.SyncTest.tearDown

    def setUp(self):
        test_sync.SyncTest.setUp(self)
        c = self.client
        with Session(self.engine) as session:
            food = Food(name="Grandma's lentils", source="user", owner_id=1, kcal=350)
            session.add(food)
            session.add(User(email="three@example.com", name="three"))
            for title in ("Dal", "Secret soup"):
                session.add(Recipe(owner_id=1, title=title, slug=title.lower(), servings=2))
            session.commit()
            session.add(Ingredient(recipe_id=1, position=0, name="Lentils", grams=100, food_id=food.id))
            session.commit()
        c.post("/api/household")
        c.post("/api/household/invitations", json={"email": "two@example.com"})
        self.uid = 2
        self.assertEqual(c.post("/api/household/invitations/1/accept").status_code, 200)
        self.uid = 1

    def get(self, path, uid):
        self.uid, before = uid, self.uid
        try:
            return self.client.get("/api" + path)
        finally:
            self.uid = before

    def titles(self, uid):
        return {r["title"] for r in self.get("/recipes", uid).json()}

    def share(self, recipe=1):
        self.uid = 1
        return self.client.put(f"/api/household/recipes/{recipe}")

    def test_only_shared_recipes_reach_members_and_nobody_else(self):
        self.assertEqual(self.titles(2), set())
        self.assertEqual(self.get("/recipes/1", 2).status_code, 404)
        self.assertEqual(self.share().status_code, 200)
        self.assertEqual(self.share().status_code, 200)  # again is fine
        self.assertEqual(self.titles(2), {"Dal"})
        self.assertEqual(self.titles(3), set())
        self.assertEqual(self.get("/recipes/1", 3).status_code, 404)
        self.assertEqual(self.get("/recipes/2", 2).status_code, 404)
        seen = self.get("/recipes/1", 2).json()
        self.assertEqual((seen["shared_by"], seen["can_edit"], seen["can_share"]), ("one", False, False))
        self.assertEqual(self.get("/household", 2).json()["household"]["recipes"][0]["title"], "Dal")

    def test_members_can_plan_and_copy_but_not_change_or_reshare(self):
        self.share()
        c, self.uid = self.client, 2
        self.assertEqual(c.put("/api/recipes/1", json={"title": "Mine now"}).status_code, 403)
        self.assertEqual(c.delete("/api/recipes/1").status_code, 403)
        self.assertEqual(c.patch("/api/ingredients/1", json={"grams": 1}).status_code, 403)
        self.assertEqual(c.delete("/api/household/recipes/1").status_code, 403)
        self.assertEqual(c.put("/api/household/recipes/2").status_code, 404)
        self.assertEqual(c.post("/api/plan", json={"day": "2026-12-30", "recipe_id": 1}).status_code, 200)
        copy = c.post("/api/recipes/1/variation").json()["id"]
        self.assertTrue(self.get(f"/recipes/{copy}", 2).json()["can_edit"])
        # The owner's own food counts in the recipe, but doesn't turn up among the member's foods.
        self.assertEqual(self.get("/foods/library", 2).json(), [])

    def test_unsharing_and_leaving_take_the_recipe_away(self):
        for stop in (lambda: self.client.delete("/api/household/recipes/1"), lambda: self.client.delete("/api/household")):
            self.share()
            self.uid = 2
            self.client.put("/api/favorites/1")
            self.assertEqual(len(self.get("/catalog", 2).json()["favorites"]), 1)
            self.uid = 1
            self.assertEqual(stop().status_code, 200)
            self.assertEqual(self.get("/recipes/1", 2).status_code, 404)
            self.assertEqual(self.titles(2), set())
            self.assertEqual(self.get("/catalog", 2).json()["favorites"], [])

    def test_a_member_who_leaves_takes_their_recipes_and_loses_yours(self):
        self.share()
        self.uid = 2
        mine = self.client.post("/api/recipes", json={"title": "Pasta"}).json()["id"]
        self.assertEqual(self.client.put(f"/api/household/recipes/{mine}").status_code, 200)
        self.assertEqual(self.titles(1), {"Dal", "Secret soup", "Pasta"})
        self.assertEqual(self.client.post("/api/household/leave").status_code, 200)
        self.assertEqual(self.titles(1), {"Dal", "Secret soup"})
        self.assertEqual(self.titles(2), {"Pasta"})

    def test_sync_tells_members_about_shared_recipes_only(self):
        c, self.uid = self.client, 1
        edit = lambda n: c.put(f"/api/recipes/{n}", json={"title": f"Recipe {n}"})  # noqa: E731
        self.assertEqual(self.changed(lambda: edit(1), uid=2), set())
        self.assertEqual(self.changed(lambda: c.put("/api/household/recipes/1"), uid=2), {"recipes", "household"})
        self.assertEqual(self.changed(lambda: edit(1), uid=2), {"recipes"})
        self.assertEqual(self.changed(lambda: edit(2), uid=2), set())
        self.assertEqual(self.changed(lambda: c.delete("/api/household/recipes/1"), uid=2), {"recipes", "household"})

    def test_items_say_who_added_and_changed_them(self):
        c = self.client
        item = c.post("/api/household/items", json={"kind": "grocery", "name": "Milk"}).json()
        self.assertEqual((item["added_by"], item["updated_by"]), (1, None))
        self.uid = 2
        changed = c.put(f"/api/household/items/{item['id']}", json={"kind": "grocery", "name": "Milk", "checked": True, "revision": 1}).json()
        self.assertEqual((changed["added_by"], changed["updated_by"]), (1, 2))
        with Session(self.engine) as session:
            delete_account(session, session.get(User, 2))
            self.assertIsNone(session.exec(select(HouseholdItem)).one().updated_by)


if __name__ == "__main__":
    unittest.main()
