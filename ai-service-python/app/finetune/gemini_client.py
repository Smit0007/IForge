"""Thin stdlib HTTP client for Google Gemini generateContent API."""

from __future__ import annotations

import json
import logging
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

from app.resilience import CircuitBreaker

logger = logging.getLogger(__name__)

_GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"


class GeminiClient:
    """Calls Gemini ``generateContent`` using stdlib ``urllib.request``."""

    def __init__(
        self,
        api_key: str | None = None,
        model: str = "gemini-flash-lite-latest",
        timeout_seconds: float = 15.0,
        circuit_breaker: CircuitBreaker | None = None,
    ) -> None:
        self.api_key = (api_key or "").strip() or None
        self.model = (model or "gemini-flash-lite-latest").strip()
        self.timeout_seconds = max(1.0, float(timeout_seconds))
        self.circuit_breaker = circuit_breaker or CircuitBreaker(
            failure_threshold=3,
            recovery_timeout_seconds=30.0,
            name="gemini",
        )

    @property
    def is_available(self) -> bool:
        return bool(self.api_key)

    def generate_content(
        self,
        *,
        system_prompt: str,
        user_prompt: str,
        temperature: float = 0.2,
        max_tokens: int = 500,
    ) -> tuple[str, int] | None:
        """Return ``(text, total_tokens)`` or ``None`` when unconfigured or unavailable."""
        if not self.api_key:
            return None

        encoded_model = urllib.parse.quote(self.model, safe="")
        url = f"{_GEMINI_API_BASE}/{encoded_model}:generateContent"

        payload: dict[str, Any] = {
            "contents": [
                {
                    "role": "user",
                    "parts": [{"text": user_prompt}],
                }
            ],
            "generationConfig": {
                "temperature": temperature,
                "maxOutputTokens": max_tokens,
            },
        }
        if system_prompt and system_prompt.strip():
            payload["systemInstruction"] = {
                "parts": [{"text": system_prompt}],
            }

        body = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=body,
            headers={
                "Content-Type": "application/json",
                "x-goog-api-key": self.api_key,
            },
            method="POST",
        )

        if not self.circuit_breaker.allow_request():
            logger.warning("Gemini circuit breaker is OPEN; skipping call (model=%s)", self.model)
            return None

        try:
            with urllib.request.urlopen(req, timeout=self.timeout_seconds) as resp:
                data = json.loads(resp.read().decode("utf-8"))
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError) as exc:
            self.circuit_breaker.record_failure()
            logger.warning("Gemini generateContent call failed (model=%s): %s", self.model, exc)
            return None

        candidates = data.get("candidates") or []
        if not candidates:
            return None
        parts = ((candidates[0].get("content") or {}).get("parts")) or []
        text = "".join(str(p.get("text") or "") for p in parts).strip()
        if not text:
            return None

        self.circuit_breaker.record_success()
        usage = data.get("usageMetadata") or {}
        total_tokens = int(usage.get("totalTokenCount") or max(1, len(text) // 4))
        return text, total_tokens
