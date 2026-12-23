"""Thin HTTP client for vLLM and Hugging Face TGI inference servers."""

from __future__ import annotations

import logging
from typing import Any

import httpx

from app.resilience import CircuitBreaker

logger = logging.getLogger(__name__)


class VLLMClient:
    """Calls OpenAI-compatible vLLM (/v1/chat/completions) or TGI (/generate or /v1/chat/completions)."""

    def __init__(
        self,
        timeout_seconds: float = 15.0,
        circuit_breaker: CircuitBreaker | None = None,
    ) -> None:
        self.timeout_seconds = max(1.0, float(timeout_seconds))
        self.circuit_breaker = circuit_breaker or CircuitBreaker(
            failure_threshold=3,
            recovery_timeout_seconds=30.0,
            name="vllm",
        )
        self.last_error: str | None = None

    @staticmethod
    def _format_error(exc: Exception) -> str:
        msg = str(exc).split("?")[0].strip()
        if len(msg) > 240:
            msg = msg[:240] + "..."
        return f"{type(exc).__name__}: {msg}" if msg else type(exc).__name__

    def chat_completion(
        self,
        *,
        endpoint_url: str,
        provider: str,
        model: str,
        system_prompt: str,
        user_prompt: str,
        temperature: float = 0.2,
        max_tokens: int = 500,
    ) -> tuple[str, int] | None:
        """Return (text, total_tokens) or None when the endpoint is unavailable/fails."""
        self.last_error = None
        if not self.circuit_breaker.allow_request():
            self.last_error = "CircuitBreakerOpen: vLLM/TGI circuit breaker is OPEN"
            logger.warning("vLLM/TGI circuit breaker is OPEN; skipping call (%s)", endpoint_url)
            return None
        base = endpoint_url.rstrip("/")
        norm_provider = provider.upper().strip()

        if norm_provider == "TGI":
            result = self._call_openai_compat(base, model, system_prompt, user_prompt, temperature, max_tokens)
            if result is not None:
                self.last_error = None
                self.circuit_breaker.record_success()
                return result
            result = self._call_tgi_generate(base, system_prompt, user_prompt, temperature, max_tokens)
            if result is not None:
                self.last_error = None
                self.circuit_breaker.record_success()
            else:
                self.circuit_breaker.record_failure()
            return result

        result = self._call_openai_compat(base, model, system_prompt, user_prompt, temperature, max_tokens)
        if result is not None:
            self.last_error = None
            self.circuit_breaker.record_success()
        else:
            self.circuit_breaker.record_failure()
        return result

    def _call_openai_compat(
        self,
        base_url: str,
        model: str,
        system_prompt: str,
        user_prompt: str,
        temperature: float,
        max_tokens: int,
    ) -> tuple[str, int] | None:
        url = base_url if base_url.endswith("/v1/chat/completions") else f"{base_url}/v1/chat/completions"
        payload: dict[str, Any] = {
            "model": model,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
            "temperature": temperature,
            "max_tokens": max_tokens,
        }
        try:
            with httpx.Client(timeout=self.timeout_seconds) as client:
                resp = client.post(url, json=payload)
                resp.raise_for_status()
                data = resp.json()
            choices = data.get("choices") or []
            if not choices:
                return None
            message = choices[0].get("message") or {}
            content = str(message.get("content") or "").strip()
            if not content:
                return None
            usage = data.get("usage") or {}
            tokens = int(usage.get("total_tokens") or max(1, len(content) // 4))
            return content, tokens
        except Exception as exc:
            self.last_error = self._format_error(exc)
            logger.warning("OpenAI-compatible inference call failed (%s): %s", url, self.last_error)
            return None

    def _call_tgi_generate(
        self,
        base_url: str,
        system_prompt: str,
        user_prompt: str,
        temperature: float,
        max_tokens: int,
    ) -> tuple[str, int] | None:
        url = base_url if base_url.endswith("/generate") else f"{base_url}/generate"
        prompt = f"<|system|>\n{system_prompt}\n<|user|>\n{user_prompt}\n<|assistant|>\n"
        payload: dict[str, Any] = {
            "inputs": prompt,
            "parameters": {
                "temperature": max(temperature, 0.01),
                "max_new_tokens": max_tokens,
                "return_full_text": False,
            },
        }
        try:
            with httpx.Client(timeout=self.timeout_seconds) as client:
                resp = client.post(url, json=payload)
                resp.raise_for_status()
                data = resp.json()
            content = str(data.get("generated_text") or "").strip()
            if not content:
                return None
            details = data.get("details") or {}
            tokens = int(details.get("generated_tokens") or max(1, len(content) // 4))
            return content, tokens
        except Exception as exc:
            self.last_error = self._format_error(exc)
            logger.warning("TGI /generate call failed (%s): %s", url, self.last_error)
            return None
