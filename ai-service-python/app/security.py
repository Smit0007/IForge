"""Security helpers for internal API authentication, path containment, and proxy IP resolution."""

from __future__ import annotations

import hmac
import os


def is_path_within_dir(file_path: str | os.PathLike[str], base_dir: str | os.PathLike[str]) -> bool:
    """Return True iff ``file_path`` resolves strictly within ``base_dir``.

    Resolves symlinks and ``..`` segments using ``os.path.realpath`` and
    guards against sibling-prefix collisions via ``os.path.commonpath``.
    """
    raw_path = str(file_path).strip()
    raw_base = str(base_dir).strip()
    if not raw_path or not raw_base:
        return False

    base_real = os.path.realpath(raw_base)
    target_real = os.path.realpath(raw_path)
    try:
        common = os.path.commonpath([base_real, target_real])
    except ValueError:
        return False
    return common == base_real and target_real != base_real


def verify_internal_api_key(provided: str | None, expected: str | None) -> bool:
    """Verify an internal service API key using constant-time comparison.

    When ``expected`` is empty or ``None``, authentication is treated as disabled
    and this helper returns ``True``.
    """
    if not expected or not expected.strip():
        return True
    if not provided:
        return False
    return hmac.compare_digest(provided.encode("utf-8"), expected.strip().encode("utf-8"))


def resolve_client_ip(
    client_host: str | None,
    forwarded_for: str | None,
    trusted_proxies: set[str] | frozenset[str],
) -> str:
    """Return the client IP, trusting ``X-Forwarded-For`` only from trusted proxies."""
    host = (client_host or "").strip()
    if host and host in trusted_proxies and forwarded_for:
        first_hop = forwarded_for.split(",")[0].strip()
        if first_hop:
            return first_hop
    return host or "unknown"
