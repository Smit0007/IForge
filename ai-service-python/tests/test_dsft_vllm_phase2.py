"""Phase 2 regression tests for DSFT adapter routing, compatibility, and vLLM error diagnostics."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

import httpx

from app.finetune.router import LLMRouter, resolve_serving_model_id, validate_adapter_compatibility
from app.finetune.vllm_client import VLLMClient
from app.resilience import CircuitBreaker
from app.routing.routing_log import RoutingDecisionLogger


class _DummyVLLM:
    def __init__(self, result=None, last_error: str | None = None) -> None:
        self.calls: list[dict] = []
        self._result = result
        self.last_error = last_error

    def chat_completion(self, **kwargs):
        self.calls.append(kwargs)
        return self._result


class _DummyGemini:
    def __init__(self, result=None, api_key: str | None = None, model: str = "gemini-test") -> None:
        self.api_key = api_key
        self.model = model
        self._result = result
        self.calls: list[dict] = []

    @property
    def is_available(self) -> bool:
        return bool(self.api_key)

    def generate_content(self, **kwargs):
        self.calls.append(kwargs)
        return self._result


class TestDsftVllmPhase2(unittest.TestCase):
    def _router_with_qwen_vllm(self, vllm: _DummyVLLM, gemini: _DummyGemini | None = None) -> tuple[LLMRouter, RoutingDecisionLogger]:
        rlog = RoutingDecisionLogger()
        router = LLMRouter(vllm_client=vllm, gemini_client=gemini or _DummyGemini(), routing_logger=rlog)
        router.create_model(
            {
                "name": "qwen-vllm",
                "version": "1.0.0",
                "provider": "VLLM",
                "endpoint_url": "http://vllm.local:8001",
                "base_model": "Qwen/Qwen2.5-3B-Instruct",
                "target_agent": "Coder",
                "status": "ACTIVE",
                "is_default": True,
                "lora_config": {"adapter_aliases": {"db-uuid-se": "software-engineering-v1"}},
            }
        )
        return router, rlog

    @patch("app.db.get_conn", side_effect=RuntimeError("no db"))
    def test_adapter_model_id_reaches_vllm_client(self, _mock_db) -> None:
        vllm = _DummyVLLM(result=("ok", 10))
        router, _ = self._router_with_qwen_vllm(vllm)
        text, tokens, meta = router.generate(
            agent_name="Coder",
            system_prompt="SYS_RAG",
            user_prompt="Refactor this Python API endpoint for performance",
            fallback="offline",
            domain="software_engineering",
            adapter_id="db-uuid-se",
            adapter_version="v1",
            adapter_base_model="Qwen/Qwen2.5-3B-Instruct",
            deployment_status="ACTIVE",
        )
        self.assertEqual(text, "ok")
        self.assertEqual(tokens, 10)
        self.assertEqual(vllm.calls[0]["model"], "software-engineering-v1")
        self.assertEqual(meta["serving_model_id"], "software-engineering-v1")
        self.assertEqual(vllm.calls[0]["system_prompt"], "SYS_RAG")
        self.assertEqual(vllm.calls[0]["user_prompt"], "Refactor this Python API endpoint for performance")

    @patch("app.db.get_conn", side_effect=RuntimeError("no db"))
    def test_no_adapter_selects_configured_base_model(self, _mock_db) -> None:
        vllm = _DummyVLLM(result=("base-ok", 7))
        router, _ = self._router_with_qwen_vllm(vllm)
        router.generate(
            agent_name="Coder",
            system_prompt="SYS",
            user_prompt="Prove the Cauchy-Schwarz inequality in mathematics",
            fallback="offline",
            domain="mathematics",
        )
        self.assertEqual(vllm.calls[0]["model"], "Qwen/Qwen2.5-3B-Instruct")

    @patch("app.db.get_conn", side_effect=RuntimeError("no db"))
    def test_qwen_adapter_blocked_for_llama_base(self, _mock_db) -> None:
        vllm = _DummyVLLM(result=("llama-ok", 5))
        rlog = RoutingDecisionLogger()
        router = LLMRouter(vllm_client=vllm, gemini_client=_DummyGemini(), routing_logger=rlog)
        router.create_model(
            {
                "name": "llama-vllm",
                "version": "1.0.0",
                "provider": "VLLM",
                "endpoint_url": "http://vllm.local:8001",
                "base_model": "meta-llama/Llama-3.1-8B-Instruct",
                "target_agent": "Critic",
                "status": "ACTIVE",
                "is_default": True,
            }
        )
        _, _, meta = router.generate(
            agent_name="Critic",
            system_prompt="SYS",
            user_prompt="Review Python service code",
            fallback="offline",
            domain="software_engineering",
            adapter_id="software-engineering-v1",
            adapter_base_model="Qwen/Qwen2.5-3B-Instruct",
            deployment_status="ACTIVE",
        )
        self.assertIsNone(meta["adapter_id"])
        self.assertIn("base_model_mismatch", meta["fallback_reason"])
        self.assertEqual(vllm.calls[0]["model"], "meta-llama/Llama-3.1-8B-Instruct")

    @patch("app.db.get_conn", side_effect=RuntimeError("no db"))
    def test_vllm_failure_triggers_gemini_fallback_and_preserves_reason(self, _mock_db) -> None:
        vllm = _DummyVLLM(result=None, last_error="ConnectError: Connection refused")
        gemini = _DummyGemini(result=("gemini-ans", 12), api_key="test-key", model="gemini-flash-lite-latest")
        router, rlog = self._router_with_qwen_vllm(vllm, gemini)
        text, _, meta = router.generate(
            agent_name="Coder",
            system_prompt="SYS",
            user_prompt="Write a SQL query",
            fallback="offline",
            domain="software_engineering",
        )
        self.assertEqual(text, "gemini-ans")
        self.assertEqual(meta["provider"], "GEMINI")
        self.assertEqual(meta["fallback_reason"], "ConnectError: Connection refused")
        self.assertEqual(rlog.recent(1)[0].fallback_reason, "ConnectError: Connection refused")

    def test_compatibility_checks_revision_rank_and_artifact(self) -> None:
        ok, reason = validate_adapter_compatibility(
            target_base_model="Qwen/Qwen2.5-3B-Instruct",
            adapter_base_model="Qwen/Qwen2.5-3B-Instruct",
            adapter_base_revision="abc123",
            expected_base_revision="def456",
        )
        self.assertFalse(ok)
        self.assertIn("base_revision_mismatch", reason or "")

        ok, reason = validate_adapter_compatibility(
            target_base_model="Qwen/Qwen2.5-3B-Instruct",
            adapter_lora_rank=32,
            max_lora_rank=16,
        )
        self.assertFalse(ok)
        self.assertIn("lora_rank_exceeded", reason or "")

        with tempfile.TemporaryDirectory() as tmp:
            ok, reason = validate_adapter_compatibility(
                target_base_model="Qwen/Qwen2.5-3B-Instruct",
                adapter_path=tmp,
            )
            self.assertFalse(ok)
            self.assertIn("adapter_artifact_missing", reason or "")
            Path(tmp, "adapter_config.json").write_text(json.dumps({"r": 16}), encoding="utf-8")
            ok, reason = validate_adapter_compatibility(
                target_base_model="Qwen/Qwen2.5-3B-Instruct",
                adapter_path=tmp,
            )
            self.assertTrue(ok)
            self.assertIsNone(reason)

    def test_resolve_serving_model_id_precedence(self) -> None:
        self.assertEqual(
            resolve_serving_model_id(
                base_model="Qwen/Qwen2.5-3B-Instruct",
                selected_adapter_id="db-1",
                served_model_name="explicit-lora",
                model_lora_config={"adapter_aliases": {"db-1": "alias-lora"}},
            ),
            "explicit-lora",
        )
        self.assertEqual(
            resolve_serving_model_id(
                base_model="Qwen/Qwen2.5-3B-Instruct",
                selected_adapter_id="db-1",
                model_lora_config={"adapter_aliases": {"db-1": "alias-lora"}},
            ),
            "alias-lora",
        )

    def test_vllm_client_preserves_timeout_and_circuit_breaker_errors(self) -> None:
        cb = CircuitBreaker(failure_threshold=1, recovery_timeout_seconds=60.0, name="test-vllm")
        client = VLLMClient(timeout_seconds=1.0, circuit_breaker=cb)
        with patch("httpx.Client.post", side_effect=httpx.TimeoutException("timed out?token=secret")):
            res = client.chat_completion(
                endpoint_url="http://vllm.local:8001",
                provider="VLLM",
                model="m",
                system_prompt="s",
                user_prompt="u",
            )
        self.assertIsNone(res)
        self.assertIn("TimeoutException", client.last_error or "")
        self.assertNotIn("secret", client.last_error or "")

        res2 = client.chat_completion(
            endpoint_url="http://vllm.local:8001",
            provider="VLLM",
            model="m",
            system_prompt="s",
            user_prompt="u",
        )
        self.assertIsNone(res2)
        self.assertIn("CircuitBreakerOpen", client.last_error or "")


if __name__ == "__main__":
    unittest.main()
