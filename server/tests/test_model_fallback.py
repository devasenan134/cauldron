import unittest
from unittest.mock import Mock, patch

from app import importer


class ModelFallbackTest(unittest.TestCase):
    def test_unavailable_primary_model_uses_fallback(self):
        denied = Mock(status_code=403)
        accepted = Mock(status_code=200)
        accepted.json.return_value = {"candidates": []}
        client = Mock()
        client.__enter__ = Mock(return_value=client)
        client.__exit__ = Mock(return_value=None)
        client.post.side_effect = [denied, accepted]
        result = {"is_recipe": False}

        with patch.object(importer, "GEMINI_MODEL", "gemini-helium"), \
             patch.object(importer, "GEMINI_FALLBACK", "gemini-3.5-flash-lite"), \
             patch.object(importer.httpx, "Client", return_value=client), \
             patch.object(importer, "parse", return_value=result):
            response = importer.ask_gemini([{"text": "recipe"}], "the recipe")

        self.assertEqual(response, result)
        self.assertIn("/models/gemini-helium:generateContent", client.post.call_args_list[0].args[0])
        self.assertIn("/models/gemini-3.5-flash-lite:generateContent", client.post.call_args_list[1].args[0])

    def ask(self, *codes, **config):
        client = Mock()
        client.__enter__ = Mock(return_value=client)
        client.__exit__ = Mock(return_value=None)
        sent = []

        def post(url, json):
            sent.append((url.split("/models/")[1].split(":")[0], json["generationConfig"].get("mediaResolution")))
            return Mock(status_code=codes[len(sent) - 1])
        client.post.side_effect = post
        with patch.object(importer.httpx, "Client", return_value=client), patch.object(importer.time, "sleep"), \
             patch.object(importer, "parse", return_value={}):
            importer.ask_gemini([{"text": "recipe"}], "the recipe", **config)
        return sent

    def test_quota_moves_down_the_list(self):
        self.assertEqual([m for m, _ in self.ask(429, 429, 429, 429, 200)],
                         ["gemini-helium"] * 2 + ["gemini-4-hydrogen"] * 2 + ["gemini-3.5-flash-lite"])

    def test_detail_setting_refused(self):
        self.assertEqual(self.ask(400, 200, mediaResolution="MEDIA_RESOLUTION_HIGH"),
                         [("gemini-helium", "MEDIA_RESOLUTION_HIGH"), ("gemini-helium", None)])

    def test_short_videos_are_read_at_full_detail(self):
        self.assertEqual([importer.video_detail(s)[17:] for s in (45, 300, 301, None)], ["HIGH", "HIGH", "LOW", "LOW"])


if __name__ == "__main__":
    unittest.main()
