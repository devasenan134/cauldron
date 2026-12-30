import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from fastapi.testclient import TestClient
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine

from app import food_photo, importer
from app.db import get_session
from app.deps import current_user
from app.main import app
from app.models import Recipe, User

VIDEO = "https://www.youtube.com/watch?v=abcdefghijk"
COVER = "/api/images/0123456789abcdef01234567.jpg"
JPEG = b"\xff\xd8 a photo"


def stream(host="r1.googlevideo.com", w=1280, h=720, codec="avc1", protocol="https"):
    return {"url": f"https://{host}/v", "width": w, "height": h, "vcodec": codec, "protocol": protocol}


class PickTest(unittest.TestCase):
    def test_moment(self):
        for said, length, want in ((12.5, 60, 12.5), (60, 60, 59), (61, 60, None), (None, 60, None), ("soon", 60, None), (-1, 60, None),
                                   (float("nan"), 60, None), (5, None, 5)):
            self.assertEqual(food_photo.seconds_in({"food_photo_seconds": said}, length), want, (said, length))
        self.assertIsNone(food_photo.seconds_in({}, 60))

    def test_stream(self):
        hd, full, small, tall = stream(), stream(w=1920, h=1080), stream(w=640, h=360), stream(w=720, h=1280)
        self.assertIs(food_photo.stream({"formats": [small, full, hd]}), hd)
        self.assertIs(food_photo.stream({"formats": [small, full]}), full)
        self.assertIs(food_photo.stream({"formats": [small, tall]}), tall)
        self.assertIs(food_photo.stream({"formats": [stream(codec="av01"), hd]}), hd)
        self.assertIsNone(food_photo.stream({"formats": [stream(host="example.com"), stream(host="evilgooglevideo.com"), stream(protocol="m3u8"), stream(codec="none")]}))
        self.assertIsNone(food_photo.stream({}))

    def test_falls_back_to_the_nearest_still(self):
        asked = []

        def get(_, url):
            asked.append(url)
            return SimpleNamespace(status_code=200 if "/hq720_" in url else 404, content=JPEG)
        with patch.object(food_photo, "frame", return_value=None), patch.object(food_photo.httpx.Client, "get", get):
            info = {"id": "abcdefghijk", "duration": 100, "formats": [stream()]}
            self.assertEqual(food_photo.food_photo("youtube", info, 70, None), JPEG)
            self.assertIsNone(food_photo.food_photo("youtube", info | {"id": "../../etc"}, 70, None))
            self.assertIsNone(food_photo.food_photo("youtube", info, None, None))
        self.assertEqual(asked, [f"https://i.ytimg.com/vi/abcdefghijk/{n}3.jpg" for n in ("maxres", "hq720_")])

    def test_no_ffmpeg_is_no_photo(self):
        with patch.object(food_photo, "FFMPEG", "no-such-program"), self.assertLogs("cauldron.photo", "WARNING"):
            self.assertIsNone(food_photo.frame("x.mp4", 1))

    def test_covers(self):
        def cover(image, video=VIDEO):
            return food_photo.is_cover(Recipe(title="", slug="", owner_id=1, image_url=image, video_url=video))
        self.assertTrue(cover(COVER) and cover(None) and cover("https://i.ytimg.com/vi/x/hq.jpg"))
        self.assertFalse(cover(COVER, None) or cover("/api/images/Zk3_mine-uploaded22ch.jpg") or cover("/api/images/food-0123456789abcdef01234567.jpg"))


class EndpointTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        SQLModel.metadata.create_all(self.engine)
        self.dir = tempfile.TemporaryDirectory()
        with Session(self.engine, expire_on_commit=False) as s:
            self.user, self.other = User(email="a@example.com"), User(email="b@example.com")
            s.add_all([self.user, self.other])
            s.commit()
            rows = [Recipe(owner_id=self.user.id, title="Curry", slug="c", image_url=COVER, video_url=VIDEO),
                    Recipe(owner_id=self.other.id, title="Theirs", slug="t", image_url=COVER, video_url=VIDEO),
                    Recipe(owner_id=self.user.id, title="Written", slug="w"),
                    Recipe(owner_id=self.user.id, title="Odd", slug="o", video_url="http://127.0.0.1/video")]
            s.add_all(rows)
            s.commit()
            self.curry, self.theirs, self.written, self.odd = (r.id for r in rows)

        def session_override():
            with Session(self.engine) as session:
                yield session
        app.dependency_overrides[get_session] = session_override
        app.dependency_overrides[current_user] = lambda: self.user
        self.client = TestClient(app)
        for p in (patch.object(importer, "engine", self.engine), patch.object(importer, "IMAGE_DIR", Path(self.dir.name)),
                  patch.object(importer, "GEMINI_KEY", "key"), patch.object(importer, "video_info", return_value={"id": "abcdefghijk", "duration": 60})):
            p.start()
            self.addCleanup(p.stop)

    def tearDown(self):
        self.client.close()
        app.dependency_overrides.clear()
        self.engine.dispose()
        self.dir.cleanup()

    def go(self, answer, photo):
        with patch.object(importer, "ask_gemini", return_value=answer), patch.object(food_photo, "food_photo", return_value=photo):
            r = self.client.post(f"/api/import/photo/{self.curry}")
        self.assertEqual(r.status_code, 200, r.text)
        return self.client.get(f"/api/import/{r.json()['id']}").json(), self.client.get(f"/api/recipes/{self.curry}").json()

    def test_replaces_the_cover(self):
        self.assertTrue(self.client.get(f"/api/recipes/{self.curry}").json()["video_cover"])
        job, recipe = self.go({"food_photo_seconds": 50}, JPEG)
        self.assertEqual((job["status"], job["recipe_id"]), ("done", self.curry))
        self.assertFalse(recipe["video_cover"])
        self.assertEqual(self.client.get(recipe["image_url"]).status_code, 404)  # served from the real folder, not this one
        self.assertEqual((Path(self.dir.name) / recipe["image_url"].rsplit("/", 1)[1]).read_bytes(), JPEG)

    def test_keeps_the_cover_when_there_is_no_photo(self):
        job, recipe = self.go({"food_photo_seconds": None}, None)
        self.assertEqual((job["status"], recipe["image_url"]), ("failed", COVER))

    def test_only_your_own_video_recipes(self):
        self.assertEqual([self.client.post(f"/api/import/photo/{i}").status_code for i in (self.theirs, self.written, self.odd, 999)], [404, 400, 400, 404])


if __name__ == "__main__":
    unittest.main()
