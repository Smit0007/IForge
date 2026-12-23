"""Security hardening and Gemini fallback unit tests (stdlib unittest)."""

from __future__ import annotations

import json
import math
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from app.finetune.gemini_client import GeminiClient
from app.security import is_path_within_dir, resolve_client_ip, verify_internal_api_key


class PathContainmentTests(unittest.TestCase):
    def test_valid_paths_within_upload_dir(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            nested = Path(tmp) / "project-1" / "doc.pdf"
            nested.parent.mkdir(parents=True, exist_ok=True)
            nested.write_text("hello", encoding="utf-8")

            self.assertTrue(is_path_within_dir(nested, tmp))
            self.assertTrue(is_path_within_dir(Path(tmp) / "a.txt", tmp))

    def test_rejects_traversal_and_prefix_collision(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp) / "uploads"
            sibling = Path(tmp) / "uploads_evil"
            base.mkdir()
            sibling.mkdir()
            evil_file = sibling / "secret.txt"
            evil_file.write_text("nope", encoding="utf-8")

            self.assertFalse(is_path_within_dir(base / ".." / "etc" / "passwd", base))
            self.assertFalse(is_path_within_dir(evil_file, base))
            self.assertFalse(is_path_within_dir(base, base))
            self.assertFalse(is_path_within_dir("", base))
            self.assertFalse(is_path_within_dir(base / "a.txt", ""))


class InternalApiKeyTests(unittest.TestCase):
    def test_disabled_when_expected_is_empty(self) -> None:
        self.assertTrue(verify_internal_api_key(None, None))
        self.assertTrue(verify_internal_api_key("", ""))
        self.assertTrue(verify_internal_api_key("anything", "   "))

    def test_constant_time_verification(self) -> None:
        secret = "super-secret-internal-key-123"
        self.assertTrue(verify_internal_api_key(secret, secret))
        self.assertFalse(verify_internal_api_key(None, secret))
        self.assertFalse(verify_internal_api_key("", secret))
        self.assertFalse(verify_internal_api_key("wrong-key", secret))
        self.assertFalse(verify_internal_api_key(secret + "x", secret))


class TrustedProxyIpTests(unittest.TestCase):
    def test_untrusted_client_cannot_spoof_xff(self) -> None:
        trusted = frozenset({"10.0.0.1", "127.0.0.1"})
        self.assertEqual(
            resolve_client_ip("203.0.113.9", "198.51.100.42", trusted),
            "203.0.113.9",
        )
        self.assertEqual(
            resolve_client_ip(None, "198.51.100.42", trusted),
            "unknown",
        )

    def test_trusted_proxy_uses_first_xff_hop(self) -> None:
        trusted = frozenset({"10.0.0.1", "127.0.0.1"})
        self.assertEqual(
            resolve_client_ip("10.0.0.1", "198.51.100.42, 10.0.0.1", trusted),
            "198.51.100.42",
        )
        self.assertEqual(
            resolve_client_ip("127.0.0.1", None, trusted),
            "127.0.0.1",
        )


class _FakeHttpResponse:
    def __init__(self, payload: dict) -> None:
        self._raw = json.dumps(payload).encode("utf-8")

    def read(self) -> bytes:
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False


class GeminiFallbackTests(unittest.TestCase):
    def test_gemini_client_unavailable_without_key(self) -> None:
        client = GeminiClient(api_key=None, model="gemini-2.5-flash")
        self.assertFalse(client.is_available)
        self.assertIsNone(client.generate_content(system_prompt="sys", user_prompt="hi"))

        blank = GeminiClient(api_key="   ")
        self.assertFalse(blank.is_available)
        self.assertIsNone(blank.generate_content(system_prompt="sys", user_prompt="hi"))

    def test_gemini_client_parses_mocked_response(self) -> None:
        client = GeminiClient(api_key="fake-test-key", model="gemini-2.5-flash")
        self.assertTrue(client.is_available)

        fake_resp = _FakeHttpResponse(
            {
                "candidates": [{"content": {"parts": [{"text": "Hello from Gemini"}]}}],
                "usageMetadata": {"totalTokenCount": 42},
            }
        )
        with patch("urllib.request.urlopen", return_value=fake_resp) as mock_open:
            result = client.generate_content(system_prompt="Be brief.", user_prompt="Hi")

        self.assertEqual(result, ("Hello from Gemini", 42))
        mock_open.assert_called_once()
        req = mock_open.call_args.args[0]
        self.assertEqual(req.get_header("X-goog-api-key"), "fake-test-key")
        self.assertNotIn("fake-test-key", req.full_url)

    def test_embedder_fallback_and_normalization_without_deps(self) -> None:
        # Import embedder cleanly when pydantic_settings is available; otherwise test helper contract via GeminiClient.
        try:
            from app.ingestion.embedder import deterministic_embedding, gemini_embed_text, normalize_and_resize
        except ModuleNotFoundError:
            self.skipTest("pydantic_settings is not installed in this Python environment")

        # Unset key returns None immediately without network access.
        with patch("urllib.request.urlopen") as mock_open:
            self.assertIsNone(gemini_embed_text("hello", api_key=None))
            mock_open.assert_not_called()

        # Pad & L2-normalize to 1536 dims.
        padded = normalize_and_resize([3.0, 4.0], 1536)
        self.assertEqual(len(padded), 1536)
        norm = math.sqrt(sum(v * v for v in padded))
        self.assertAlmostEqual(norm, 1.0, places=6)
        self.assertAlmostEqual(padded[0], 0.6, places=6)
        self.assertAlmostEqual(padded[1], 0.8, places=6)

        # Truncate & L2-normalize.
        truncated = normalize_and_resize([1.0] * 10, 4)
        self.assertEqual(len(truncated), 4)
        self.assertAlmostEqual(math.sqrt(sum(v * v for v in truncated)), 1.0, places=6)

        # Deterministic offline vector shape.
        det = deterministic_embedding("security hardening test", dim=1536)
        self.assertEqual(len(det), 1536)
        self.assertAlmostEqual(math.sqrt(sum(v * v for v in det)), 1.0, places=6)


if __name__ == "__main__":
    unittest.main()
