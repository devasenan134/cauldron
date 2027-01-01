import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from sqlmodel import Session, SQLModel, create_engine, select

from app import starter
from app.models import Recipe


class StarterPhotoTest(unittest.TestCase):
    def test_bundled_photos_on_clean_install(self):
        engine = create_engine("sqlite://")
        SQLModel.metadata.create_all(engine)
        with TemporaryDirectory() as folder, Session(engine) as session:
            images = Path(folder) / "images"
            with patch.object(starter, "IMAGE_DIR", images):
                starter.seed(session)
                for slug in ("ginger-garlic-paste", "onion-tomato-masala", "quinoa-chickpea-salad"):
                    recipe = session.exec(select(Recipe).where(Recipe.slug == slug)).one()
                    self.assertTrue(recipe.image_url.startswith("/api/images/"))
                    name = Path(recipe.image_url).name
                    self.assertEqual((images / name).read_bytes(), (starter.FILE.parent / "photos" / name).read_bytes())
                self.assertEqual(starter.seed(session), 0)
