"""Structured JSON logging and X-Correlation-Id propagation helpers."""

from __future__ import annotations

import json
import logging
import re
import uuid
from contextvars import ContextVar, Token
from datetime import datetime, timezone
from typing import Any

CORRELATION_ID_HEADER = "X-Correlation-Id"

_VALID_CID_RE = re.compile(r"^[a-zA-Z0-9._-]{1,128}$")
_correlation_id_var: ContextVar[str | None] = ContextVar("correlation_id", default=None)


def get_correlation_id() -> str | None:
    return _correlation_id_var.get()


def set_correlation_id(correlation_id: str | None) -> Token[str | None]:
    return _correlation_id_var.set(correlation_id)


def reset_correlation_id(token: Token[str | None]) -> None:
    _correlation_id_var.reset(token)


def generate_correlation_id() -> str:
    return str(uuid.uuid4())


def resolve_correlation_id(header_value: str | None) -> str:
    """Return a sanitized incoming correlation ID or generate a new UUID4."""
    if header_value:
        candidate = header_value.strip()
        if _VALID_CID_RE.match(candidate):
            return candidate
    return generate_correlation_id()


class JsonLogFormatter(logging.Formatter):
    """Formats log records as single-line JSON including correlation_id."""

    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
            "correlation_id": getattr(record, "correlation_id", None) or get_correlation_id(),
        }
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(payload, ensure_ascii=False)


def configure_json_logging(level: int = logging.INFO) -> None:
    """Install the JSON formatter on the root logger (idempotent)."""
    root = logging.getLogger()
    root.setLevel(level)
    if not root.handlers:
        handler = logging.StreamHandler()
        handler.setFormatter(JsonLogFormatter())
        root.addHandler(handler)
        return
    for handler in root.handlers:
        handler.setFormatter(JsonLogFormatter())
