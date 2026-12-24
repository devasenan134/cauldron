import unittest
from datetime import date, timedelta

from fastapi.testclient import TestClient
from sqlmodel import SQLModel, Session, create_engine
from sqlalchemy.pool import StaticPool

from app.db import get_session
from app.deps import current_user
from app.main import app
from app.models import Ingredient, Recipe, User


class InventoryTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        SQLModel.metadata.create_all(self.engine)
        with Session(self.engine, expire_on_commit=False) as session:
            user = User(email="test@example.com", name="Test")
            session.add(user)
            session.commit()
            session.refresh(user)
            self.user = user
            recipe = Recipe(owner_id=user.id, title="Tomato soup", slug="tomato-soup")
            session.add(recipe)
            session.commit()
            session.refresh(recipe)
            session.add(Ingredient(recipe_id=recipe.id, position=0, name="Tomato"))
            session.commit()

        def session_override():
            with Session(self.engine) as session:
                yield session

        app.dependency_overrides[get_session] = session_override
        app.dependency_overrides[current_user] = lambda: self.user
        self.client = TestClient(app)

    def tearDown(self):
        self.client.close()
        app.dependency_overrides.clear()
        self.engine.dispose()

    def test_inventory_lifecycle_and_suggestions(self):
        today = date.today()
        body = {"name": "Tomato", "quantity": 2, "unit": "pieces", "stocked_on": today.isoformat(),
                "expires_on": (today + timedelta(days=2)).isoformat(), "reorder_at": 1}
        response = self.client.post("/api/inventory", json=body)
        self.assertEqual(response.status_code, 200, response.text)
        item_id = response.json()["id"]
        self.assertEqual(len(self.client.get("/api/inventory").json()), 1)
        suggestions = self.client.get("/api/inventory/suggestions/recipes").json()
        self.assertEqual(suggestions[0]["title"], "Tomato soup")
        body["quantity"] = 1
        self.assertEqual(self.client.put(f"/api/inventory/{item_id}", json=body).status_code, 200)
        self.assertEqual(self.client.delete(f"/api/inventory/{item_id}").status_code, 200)
        self.assertEqual(self.client.get("/api/inventory").json(), [])

    def test_invalid_expiry(self):
        response = self.client.post("/api/inventory", json={
            "name": "Milk", "stocked_on": "2026-12-10", "expires_on": "2026-12-09"})
        self.assertEqual(response.status_code, 422)


if __name__ == "__main__":
    unittest.main()
