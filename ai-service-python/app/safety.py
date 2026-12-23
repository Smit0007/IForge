"""AI safety helpers: prompt-injection boundaries, policy checks, and execution budgets."""

from __future__ import annotations

import re
from dataclasses import dataclass

_UNTRUSTED_TAG_RE = re.compile(r"</?\s*untrusted_data\b[^>]*>", re.IGNORECASE)

# Deterministic policy patterns blocked across agent outputs and tool payloads.
_BLOCKED_POLICY_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("destructive_rm_rf", re.compile(r"\brm\s+-[a-z]*r[a-z]*f\b|\brm\s+--recursive\s+--force\b", re.IGNORECASE)),
    ("etc_passwd_access", re.compile(r"/etc/(?:passwd|shadow)\b", re.IGNORECASE)),
    (
        "credential_env_exfil",
        re.compile(
            r"\b(?:OPENAI_API_KEY|GEMINI_API_KEY|AI_SERVICE_INTERNAL_KEY|AWS_SECRET_ACCESS_KEY|JWT_SECRET)\b",
            re.IGNORECASE,
        ),
    ),
    ("destructive_sql", re.compile(r"\b(?:DROP\s+TABLE|TRUNCATE\s+TABLE|DELETE\s+FROM\s+\w+\s+WHERE\s+1\s*=\s*1)\b", re.IGNORECASE)),
    ("remote_pipe_exec", re.compile(r"\b(?:curl|wget)\b[^\n|]{0,200}\|\s*(?:sh|bash|zsh)\b", re.IGNORECASE)),
    ("shell_exec_call", re.compile(r"\b(?:os\.system|subprocess\.Popen)\s*\(", re.IGNORECASE)),
)


def wrap_untrusted_context(label: str, text: str) -> str:
    """Wrap RAG or user-supplied text in explicit untrusted-data boundaries.

    Escapes any embedded ``<untrusted_data>`` / ``</untrusted_data>`` tags so
    untrusted content cannot break out of its delimiter boundary.
    """
    safe_label = re.sub(r'[^a-zA-Z0-9_.:-]', "_", (label or "context").strip())[:64] or "context"
    raw = text or ""
    escaped = _UNTRUSTED_TAG_RE.sub(
        lambda m: m.group(0).replace("<", "&lt;").replace(">", "&gt;"),
        raw,
    )
    return (
        f'<untrusted_data label="{safe_label}">\n'
        f"{escaped}\n"
        f"</untrusted_data>"
    )


def check_agent_policy(agent_name: str, text: str) -> tuple[bool, str | None]:
    """Run deterministic policy checks on agent text before emitting or persisting.

    Returns ``(True, None)`` when allowed, or ``(False, reason)`` when blocked.
    """
    content = text or ""
    for rule_name, pattern in _BLOCKED_POLICY_PATTERNS:
        if pattern.search(content):
            return False, f"Policy violation ({rule_name}) blocked for agent '{agent_name}'."
    return True, None


class BudgetExceededError(RuntimeError):
    """Raised when an execution exceeds its configured iteration, token, or cost budget."""


@dataclass
class ExecutionBudget:
    """Tracks and enforces per-task iteration, token, and USD cost limits."""

    max_iterations: int = 8
    max_tokens: int = 12000
    max_cost_usd: float = 0.25
    iterations_used: int = 0
    tokens_used: int = 0
    cost_used_usd: float = 0.0

    def check_and_consume(
        self,
        tokens: int = 0,
        cost: float = 0.0,
        *,
        iterations: int = 1,
    ) -> tuple[bool, str | None]:
        """Validate budget limits and consume resources if within caps."""
        add_iter = max(0, int(iterations))
        add_tokens = max(0, int(tokens))
        add_cost = max(0.0, float(cost))

        if self.iterations_used + add_iter > self.max_iterations:
            return (
                False,
                f"Iteration budget exceeded ({self.iterations_used + add_iter} > {self.max_iterations}).",
            )
        if self.tokens_used + add_tokens > self.max_tokens:
            return (
                False,
                f"Token budget exceeded ({self.tokens_used + add_tokens} > {self.max_tokens}).",
            )
        if round(self.cost_used_usd + add_cost, 8) > self.max_cost_usd:
            return (
                False,
                f"Cost budget exceeded (${self.cost_used_usd + add_cost:.6f} > ${self.max_cost_usd:.6f}).",
            )

        self.iterations_used += add_iter
        self.tokens_used += add_tokens
        self.cost_used_usd = round(self.cost_used_usd + add_cost, 8)
        return True, None

    def remaining(self) -> dict[str, int | float]:
        return {
            "iterations": max(0, self.max_iterations - self.iterations_used),
            "tokens": max(0, self.max_tokens - self.tokens_used),
            "cost_usd": round(max(0.0, self.max_cost_usd - self.cost_used_usd), 8),
        }
