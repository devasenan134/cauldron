import unittest
from datetime import timedelta

from sqlmodel import Session, select

from app.fridge import Lot, Need
from app.kitchen_match import amount
from app.models import Ingredient, PlanEntry
from tests.test_shopping import TODAY, ShoppingTest as Base


def need(name, *lines):
    n = Need(name)
    for label, amt, unit, grams, source in lines:
        n.add(Ingredient(recipe_id=1, position=0, name=name, label=label, amount=amt, unit=unit, grams=grams, grams_source=source), 1)
    return n


class CompareTest(unittest.TestCase):
    def share(self, n, quantity, unit=""):
        got = Lot(amount(quantity, unit)).share(n)
        return got if got is None else round(got, 2)

    def test_units(self):
        onions = need("onion", ("2", 2, None, 220, "portion"))
        self.assertEqual(self.share(onions, 1), 0.5)
        self.assertEqual(self.share(onions, 1.1, "kg"), 5)
        tomatoes = need("tomatoes", ("500 g", None, None, 500, "given"))
        self.assertEqual(self.share(tomatoes, 0.25, "kg"), 0.5)
        self.assertEqual(self.share(tomatoes, 5), 1.2)  # 120 g each
        self.assertIsNone(self.share(tomatoes, 1))  # "some tomatoes"
        milk = need("milk", ("1 cup", 1, "cup", 244, "portion"))
        self.assertEqual(self.share(milk, 1, "L"), 4.1)
        self.assertEqual(self.share(milk, 1, "cup"), 1)
        self.assertIsNone(self.share(milk, 1))
        rice = need("rice", ("200 g", None, None, 200, "given"))
        self.assertIsNone(self.share(rice, 2, "bag"))

    def test_vague_amounts_are_not_compared(self):
        basil = need("basil", ("to taste", None, None, 4, "estimate"))
        self.assertIsNone(self.share(basil, 50, "g"))
        both = need("onion", ("2", 2, None, 220, "portion"), ("300 g", None, None, 300, "given"))
        self.assertEqual(self.share(both, 260, "g"), 0.5)


class FridgeTest(Base):
    def log(self, status, day=0, **more):
        with Session(self.engine) as s:
            e = s.exec(select(PlanEntry)).first()
        r = self.client.patch(f"/api/plan/{e.id}", json={"status": status, **more})
        self.assertEqual(r.status_code, 200, r.text)
        return r.json()

    def fridge(self):
        return {i["name"]: (i["quantity"], i["unit"]) for i in self.client.get("/api/inventory").json()}

    def generate(self, first=0, last=6, **more):
        r = self.client.post("/api/grocery/generate", json={"start": str(TODAY + timedelta(days=first)), "end": str(TODAY + timedelta(days=last)), "day": str(TODAY), **more})
        self.assertEqual(r.status_code, 200, r.text)
        return {g["name"]: g["amount"] for g in r.json()}

    def test_an_add_sent_twice_is_added_once(self):
        # The app sends it again when the answer to the first one got lost.
        meal = {"day": str(TODAY), "title": "Soup", "once": "a"}
        milk = {"name": "Milk", "once": "a"}
        for path, body, listed in (("plan", meal, lambda: self.client.get(f"/api/plan?start={TODAY}&days=1").json()["days"][str(TODAY)]),
                                   ("inventory", milk, lambda: self.client.get("/api/inventory").json())):
            ids = [self.client.post(f"/api/{path}", json=b).json()["id"] for b in (body, body, body | {"once": "b"}, body | {"once": None}, body | {"once": None})]
            self.assertEqual(ids[0], ids[1])
            self.assertEqual(len(set(ids)), 4)
            self.assertEqual(len(listed()), 4)
        self.client.put(f"/api/inventory/{ids[0]}", json={"name": "Oat milk"})
        self.assertEqual(self.client.post("/api/inventory", json=milk).json()["name"], "Oat milk")

    def test_cooking_takes_from_the_fridge_and_undo_puts_it_back(self):
        self.plan(self.curry, days=0)
        self.stock("Paneer", 200, "g", expires_on=str(TODAY + timedelta(days=4)))
        self.stock("Tomatoes", 1, "kg")
        self.stock("Tomato", 100, "g", expires_on=str(TODAY + timedelta(days=1)))
        self.stock("Coconut milk", 100, "ml", reorder_at=50)
        self.stock("Rice", 1, "kg")
        before = self.fridge()
        got = self.log("eaten")
        # The tomatoes that expire first go first; what's used up is gone, unless it's kept stocked.
        self.assertEqual(self.fridge(), {"Tomatoes": (0.85, "kg"), "Coconut milk": (0, "ml"), "Rice": (1, "kg")})
        self.assertEqual(sorted(got["took"]), ["100 g Tomato", "100 ml Coconut milk", "150 g Tomatoes", "200 g Paneer"])
        self.log("eaten")  # again: nothing more
        self.assertEqual(self.fridge()["Tomatoes"], (0.85, "kg"))
        self.log("out")  # it was cooked all the same, and is in the fridge as leftovers
        self.assertEqual(self.fridge()["Tomatoes"], (0.85, "kg"))
        self.assertEqual(self.log(None)["took"], [])
        self.assertEqual(self.fridge(), before)
        self.assertEqual({i["expires_on"] for i in self.client.get("/api/inventory").json() if i["name"] == "Paneer"}, {str(TODAY + timedelta(days=4))})

    def test_more_portions_take_more(self):
        self.plan(self.curry, days=0)
        self.stock("Paneer", 1, "kg")
        self.log("eaten")
        self.assertEqual(self.fridge()["Paneer"], (0.8, "kg"))
        self.log("eaten", servings=4)
        self.assertEqual(self.fridge()["Paneer"], (0.6, "kg"))

    def test_leftovers_and_notes_take_nothing(self):
        self.stock("Paneer", 1, "kg")
        r = self.client.post("/api/plan", json={"day": str(TODAY), "status": "out"})
        self.assertEqual((r.status_code, r.json()["took"]), (200, []))
        self.plan(self.curry, days=0, cook_portions=4)
        with Session(self.engine) as s:
            batch = s.exec(select(PlanEntry).where(PlanEntry.recipe_id == self.curry)).first().id
        self.client.patch(f"/api/plan/{batch}", json={"status": "eaten"})
        self.assertEqual(self.fridge()["Paneer"], (0.6, "kg"))
        lo = self.client.post("/api/plan", json={"day": str(TODAY), "leftover_of": batch, "servings": 1}).json()["id"]
        self.assertEqual(self.client.patch(f"/api/plan/{lo}", json={"status": "eaten"}).json()["took"], [])
        self.assertEqual(self.fridge()["Paneer"], (0.6, "kg"))

    def test_meals_logged_before_this_are_left_alone(self):
        self.plan(self.curry, days=0, status="eaten")
        self.stock("Paneer", 1, "kg")
        with Session(self.engine) as s:
            e = s.exec(select(PlanEntry)).first().id
        self.client.patch(f"/api/plan/{e}", json={"servings": 4})
        self.assertEqual(self.fridge()["Paneer"], (1, "kg"))

    def test_grocery_list_leaves_out_the_fridge(self):
        self.plan(self.curry, days=2)
        self.assertEqual(self.generate(), {"Paneer": "200 g", "tomato": "250 g", "Coconut milk": "100 g"})
        self.stock("Paneer", 50, "g")
        self.stock("Tomatoes", 1, "kg")
        self.stock("Coconut milk")  # some, but how much?
        self.assertEqual(self.generate(), {"Paneer": "150 g", "Coconut milk": "100 g"})
        self.assertEqual(self.generate(use_fridge=False), {"Paneer": "200 g", "tomato": "250 g", "Coconut milk": "100 g"})

    def test_grocery_list_keeps_what_earlier_meals_use(self):
        self.plan(self.curry, days=1)
        self.plan(self.curry, days=8)
        self.stock("Paneer", 300, "g")
        self.assertEqual(self.generate(7, 13)["Paneer"], "100 g")

    def test_eaten_and_past_meals_are_not_bought_for(self):
        self.plan(self.curry, days=0, status="eaten")
        self.plan(self.curry, days=-1)
        self.assertEqual(self.generate(-3, 3), {})

    def test_ideas_look_at_amounts(self):
        self.stock("Paneer", 50, "g")
        self.stock("Tomatoes", 1, "kg")
        self.stock("Coconut milk", 1, "L")
        curry = next(i for i in self.ideas() if i["title"] == "Paneer curry")
        self.assertEqual((curry["missing"], curry["short"]), ([], [{"name": "Paneer", "need": "200 g", "have": "50 g", "buy": "150 g"}]))
        self.stock("Paneer", 1, "kg")
        self.assertEqual(self.ideas()[0]["short"], [])

    def test_alert_adds_only_the_rest(self):
        self.plan(self.curry)
        self.stock("Paneer", 50, "g")
        self.client.post("/api/shopping/alerts/add", json={"day": str(TODAY), "days": 3})
        self.assertEqual({g["name"]: g["amount"] for g in self.client.get("/api/grocery").json()}["Paneer"], "150 g")


del Base  # its own tests run where they are

if __name__ == "__main__":
    unittest.main()
