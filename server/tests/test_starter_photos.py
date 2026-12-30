"""The starter photo search: a busy Wikimedia is asked again, never taken for "no photo"."""
import sys
import unittest
from pathlib import Path
from unittest import mock

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import find_starter_photos as photos  # noqa: E402

BUSY = {"error": {"code": "cirrussearch-too-busy-error", "info": "Search is currently too busy."}}
FOUND = {"query": {"pages": {"1": {"title": "File:Hummus.jpg", "index": 1, "imageinfo": [{
    "mime": "image/jpeg", "width": 1200, "url": "https://upload.example/h.jpg", "thumburl": "https://upload.example/800.jpg",
    "descriptionurl": "https://commons.example/Hummus", "extmetadata": {"LicenseShortName": {"value": "CC BY 4.0"}}}]}}}}


def client(*answers: dict) -> httpx.Client:
    left = list(answers)
    return httpx.Client(transport=httpx.MockTransport(lambda _: httpx.Response(200, json=left.pop(0) if len(left) > 1 else left[0])))


@mock.patch.object(photos.time, "sleep")
class StarterPhotos(unittest.TestCase):
    def test_busy_search_is_asked_again(self, sleep):
        with client(BUSY, BUSY, FOUND) as http:
            self.assertEqual([c["title"] for c in photos.candidates(http, "hummus")], ["Hummus.jpg"])
        self.assertEqual(sleep.call_count, 2)

    def test_still_busy_stops_instead_of_finding_nothing(self, _):
        with client(BUSY) as http, self.assertRaises(RuntimeError):
            photos.candidates(http, "hummus")

    def test_other_errors_are_not_retried(self, sleep):
        with client({"error": {"code": "badvalue", "info": "No"}}) as http, self.assertRaises(RuntimeError):
            photos.candidates(http, "hummus")
        sleep.assert_not_called()


if __name__ == "__main__":
    unittest.main()
