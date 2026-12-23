"""Unit tests for DSFT domain classification, routing decision log, and LLMRouter integration."""

from __future__ import annotations

import unittest
from unittest.mock import patch

from app.finetune.router import LLMRouter
from app.routing.domain_classifier import SUPPORTED_DOMAINS, classify_domain
from app.routing.routing_log import RoutingDecisionLogger


def _make_router(routing_logger: RoutingDecisionLogger) -> LLMRouter:
    return LLMRouter(routing_logger=routing_logger)


class TestDsftRouting(unittest.TestCase):
    def setUp(self) -> None:
        self._db_patcher = patch("app.finetune.router.db.get_conn", side_effect=RuntimeError("no db in unit test"))
        self._db_patcher.start()

    def tearDown(self) -> None:
        self._db_patcher.stop()

    def test_supported_domains_list(self) -> None:
        expected = {
            "software_engineering",
            "mathematics",
            "medicine",
            "law",
            "finance",
            "scientific_research",
            "cybersecurity",
            "general",
        }
        self.assertEqual(set(SUPPORTED_DOMAINS), expected)

    def test_automatic_domain_classification(self) -> None:
        cases = [
            ("Refactor this Python FastAPI endpoint and add a pytest unit test.", "software_engineering"),
            ("Prove the theorem using linear algebra, eigenvalues, and a matrix proof.", "mathematics"),
            ("Patient diagnosis shows clinical symptom requiring cardiology medication dosage.", "medicine"),
            ("Review the contract indemnification clause for liability and jurisdiction.", "law"),
            ("Build a DCF valuation model using EBITDA, balance sheet, and cash flow.", "finance"),
            ("Design an experiment with a hypothesis, control group, and p-value methodology.", "scientific_research"),
            ("Patch the SQL injection vulnerability and XSS exploit identified in the OWASP pentest.", "cybersecurity"),
            ("Hello, what is a nice weekend activity?", "general"),
        ]
        for prompt, expected_domain in cases:
            with self.subTest(expected_domain=expected_domain):
                result = classify_domain(prompt)
                self.assertEqual(result.primary_domain, expected_domain)
                self.assertGreaterEqual(result.confidence, 0.0)
                self.assertLessEqual(result.confidence, 1.0)
                self.assertEqual(result.source, "heuristic")

    def test_explicit_domain_override_supported(self) -> None:
        result = classify_domain(
            "Tell me about something completely unrelated.",
            explicit_domain="Finance",
        )
        self.assertEqual(result.primary_domain, "finance")
        self.assertEqual(result.confidence, 1.0)
        self.assertEqual(result.source, "explicit")
        self.assertFalse(result.is_multi_domain)

    def test_explicit_domain_override_unsupported(self) -> None:
        result = classify_domain(
            "How do I bake sourdough bread?",
            explicit_domain="culinary-arts",
        )
        self.assertEqual(result.primary_domain, "culinary_arts")
        self.assertEqual(result.confidence, 1.0)
        self.assertEqual(result.source, "explicit")

    def test_multi_domain_detection(self) -> None:
        result = classify_domain(
            "Audit this Python FastAPI endpoint for SQL injection vulnerability, XSS exploit, and OWASP compliance."
        )
        self.assertTrue(result.is_multi_domain)
        self.assertIn(result.primary_domain, {"cybersecurity", "software_engineering"})
        self.assertIn(result.secondary_domain, {"cybersecurity", "software_engineering"})
        self.assertNotEqual(result.secondary_domain, result.primary_domain)

    def test_router_selects_approved_adapter(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        loaded: list[tuple[str, str | None, str]] = []

        def fake_loader(aid: str, ver: str | None, dom: str) -> None:
            loaded.append((aid, ver, dom))

        text, tokens, meta = router.generate(
            agent_name="Critic",
            system_prompt="You are a critic.",
            user_prompt="Refactor this Python FastAPI endpoint and add a pytest unit test.",
            fallback="offline-ok",
            domain="software_engineering",
            adapter_id="adapter-se-01",
            adapter_version="v1.2.0",
            deployment_status="APPROVED",
            adapter_loader=fake_loader,
        )
        self.assertEqual(text, "offline-ok")
        self.assertGreaterEqual(tokens, 1)
        self.assertEqual(meta["adapter_id"], "adapter-se-01")
        self.assertEqual(meta["adapter_version"], "v1.2.0")
        self.assertEqual(meta["routing_source"], "adapter")
        self.assertIsNone(meta["fallback_reason"])
        self.assertEqual(loaded, [("adapter-se-01", "v1.2.0", "software_engineering")])

        entries = rlog.recent(1)
        self.assertEqual(len(entries), 1)
        self.assertEqual(entries[0].adapter_id, "adapter-se-01")
        self.assertEqual(entries[0].adapter_version, "v1.2.0")
        self.assertEqual(entries[0].domain, "software_engineering")
        self.assertIsNone(entries[0].fallback_reason)
        self.assertTrue(entries[0].timestamp)

    def test_router_selects_active_adapter(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Calculate DCF valuation and EBITDA cash flow.",
            fallback="offline-ok",
            domain="finance",
            adapter_id="adapter-fin-02",
            adapter_version="v2.0.0",
            deployment_status="ACTIVE",
        )
        self.assertEqual(meta["adapter_id"], "adapter-fin-02")
        self.assertEqual(meta["routing_source"], "adapter")
        self.assertIsNone(meta["fallback_reason"])

    def test_router_fallback_no_adapter_available(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Prove the theorem using linear algebra and eigenvalues.",
            fallback="offline-ok",
            domain="mathematics",
        )
        self.assertIsNone(meta["adapter_id"])
        self.assertEqual(meta["fallback_reason"], "no_adapter_available")
        self.assertEqual(rlog.recent(1)[0].fallback_reason, "no_adapter_available")

    def test_router_fallback_adapter_not_active(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Review contract liability and jurisdiction.",
            fallback="offline-ok",
            domain="law",
            adapter_id="adapter-law-01",
            adapter_version="v0.1.0",
            deployment_status="STAGING",
        )
        self.assertIsNone(meta["adapter_id"])
        self.assertEqual(meta["fallback_reason"], "adapter_not_active")

    def test_router_fallback_low_confidence(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Hello there.",
            fallback="offline-ok",
            adapter_id="adapter-gen-01",
            adapter_version="v1.0.0",
            deployment_status="ACTIVE",
            confidence=0.25,
        )
        self.assertIsNone(meta["adapter_id"])
        self.assertEqual(meta["fallback_reason"], "low_confidence")

    def test_router_fallback_unsupported_domain(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Best recipe for pasta.",
            fallback="offline-ok",
            explicit_domain="culinary",
            adapter_id="adapter-cul-01",
            adapter_version="v1.0.0",
            deployment_status="ACTIVE",
        )
        self.assertIsNone(meta["adapter_id"])
        self.assertEqual(meta["fallback_reason"], "unsupported_domain")

    def test_router_fallback_adapter_load_failure(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)

        def failing_loader(aid: str, ver: str | None, dom: str) -> None:
            raise RuntimeError("corrupt safetensors")

        text, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="Patient diagnosis and cardiology medication dosage.",
            fallback="offline-ok",
            domain="medicine",
            adapter_id="adapter-med-99",
            adapter_version="v1.0.0",
            deployment_status="ACTIVE",
            adapter_loader=failing_loader,
        )
        self.assertEqual(text, "offline-ok")
        self.assertIsNone(meta["adapter_id"])
        self.assertTrue(meta["fallback_reason"].startswith("adapter_load_failure:"))
        self.assertIn("corrupt safetensors", meta["fallback_reason"])
        entry = rlog.recent(1)[0]
        self.assertEqual(entry.fallback_reason, meta["fallback_reason"])
        self.assertIsNone(entry.adapter_id)

    def test_router_preserves_legacy_generate_call(self) -> None:
        rlog = RoutingDecisionLogger()
        router = _make_router(rlog)
        text, tokens, meta = router.generate(
            agent_name="Critic",
            system_prompt="sys",
            user_prompt="hello",
            fallback="legacy-ok",
        )
        self.assertEqual(text, "legacy-ok")
        self.assertGreaterEqual(tokens, 1)
        self.assertIn("model_name", meta)
        self.assertIn("provider", meta)
        self.assertIn("routing_source", meta)


if __name__ == "__main__":
    unittest.main()
