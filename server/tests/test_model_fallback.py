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


if __name__ == "__main__":
    unittest.main()
