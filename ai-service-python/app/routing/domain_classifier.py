"""Heuristic and explicit-override domain classifier for DSFT routing."""

from __future__ import annotations

import re
from dataclasses import asdict, dataclass
from typing import Any

SUPPORTED_DOMAINS: tuple[str, ...] = (
    "software_engineering",
    "mathematics",
    "medicine",
    "law",
    "finance",
    "scientific_research",
    "cybersecurity",
    "general",
)

# Weighted keyword patterns per domain (word-boundary matched, case-insensitive).
_DOMAIN_KEYWORDS: dict[str, tuple[tuple[str, float], ...]] = {
    "software_engineering": (
        ("python", 1.5),
        ("javascript", 1.5),
        ("typescript", 1.5),
        ("java", 1.2),
        ("golang", 1.5),
        ("rust", 1.2),
        ("api", 1.2),
        ("endpoint", 1.2),
        ("refactor", 1.5),
        ("debug", 1.5),
        ("exception", 1.2),
        ("stack trace", 1.8),
        ("unit test", 1.5),
        ("pytest", 1.8),
        ("sql", 1.3),
        ("database", 1.2),
        ("schema", 1.1),
        ("microservice", 1.5),
        ("compiler", 1.5),
        ("algorithm", 1.0),
        ("function", 1.0),
        ("class", 0.8),
        ("git", 1.2),
        ("docker", 1.4),
        ("ci/cd", 1.5),
        ("frontend", 1.4),
        ("backend", 1.4),
        ("react", 1.4),
        ("fastapi", 1.8),
    ),
    "mathematics": (
        ("theorem", 1.8),
        ("proof", 1.6),
        ("lemma", 1.8),
        ("integral", 1.7),
        ("derivative", 1.7),
        ("eigenvalue", 2.0),
        ("matrix", 1.4),
        ("differential equation", 2.0),
        ("polynomial", 1.7),
        ("probability", 1.4),
        ("stochastic", 1.7),
        ("calculus", 1.8),
        ("linear algebra", 2.0),
        ("topology", 1.9),
        ("combinatorics", 1.9),
        ("equation", 1.3),
        ("converge", 1.4),
        ("prime", 1.2),
        ("logarithm", 1.6),
    ),
    "medicine": (
        ("patient", 1.5),
        ("diagnosis", 1.8),
        ("symptom", 1.6),
        ("clinical", 1.6),
        ("dosage", 1.8),
        ("medication", 1.6),
        ("prescription", 1.7),
        ("pathology", 1.9),
        ("treatment", 1.3),
        ("therapy", 1.2),
        ("cardiology", 2.0),
        ("oncology", 2.0),
        ("neurology", 2.0),
        ("antibiotic", 1.8),
        ("biopsy", 1.9),
        ("radiology", 1.9),
        ("disease", 1.3),
        ("syndrome", 1.6),
        ("pharmacokinetics", 2.0),
    ),
    "law": (
        ("statute", 1.9),
        ("contract", 1.6),
        ("liability", 1.7),
        ("jurisdiction", 1.9),
        ("plaintiff", 1.9),
        ("defendant", 1.9),
        ("litigation", 1.8),
        ("tort", 2.0),
        ("indemnification", 2.0),
        ("clause", 1.5),
        ("regulation", 1.4),
        ("compliance", 1.4),
        ("court", 1.4),
        ("precedent", 1.6),
        ("attorney", 1.7),
        ("intellectual property", 1.8),
        ("patent", 1.5),
        ("gdpr", 1.7),
        ("arbitration", 1.8),
    ),
    "finance": (
        ("portfolio", 1.6),
        ("valuation", 1.8),
        ("dcf", 2.0),
        ("ebitda", 2.0),
        ("equity", 1.6),
        ("bond", 1.5),
        ("derivative pricing", 2.0),
        ("balance sheet", 1.9),
        ("cash flow", 1.8),
        ("dividend", 1.7),
        ("inflation", 1.4),
        ("interest rate", 1.6),
        ("hedge", 1.6),
        ("sharpe ratio", 2.0),
        ("revenue", 1.3),
        ("audit", 1.3),
        ("gaap", 1.9),
        ("ifrs", 1.9),
        ("amortization", 1.8),
        ("option", 1.0),
    ),
    "scientific_research": (
        ("hypothesis", 1.7),
        ("experiment", 1.5),
        ("methodology", 1.6),
        ("peer-reviewed", 1.9),
        ("p-value", 1.9),
        ("control group", 1.8),
        ("citation", 1.6),
        ("abstract", 1.4),
        ("manuscript", 1.7),
        ("literature review", 1.9),
        ("reproducibility", 1.8),
        ("dataset", 1.2),
        ("spectroscopy", 2.0),
        ("genomics", 1.9),
        ("quantum", 1.5),
        ("catalyst", 1.6),
        ("empirical", 1.5),
        ("baseline", 1.1),
    ),
    "cybersecurity": (
        ("vulnerability", 1.8),
        ("exploit", 1.8),
        ("cve", 2.0),
        ("penetration test", 1.9),
        ("pentest", 1.9),
        ("xss", 2.0),
        ("sql injection", 2.0),
        ("csrf", 2.0),
        ("malware", 1.9),
        ("ransomware", 2.0),
        ("phishing", 1.9),
        ("firewall", 1.6),
        ("encryption", 1.5),
        ("zero-day", 2.0),
        ("siem", 1.9),
        ("owasp", 2.0),
        ("authentication", 1.3),
        ("privilege escalation", 2.0),
        ("threat model", 1.8),
    ),
}

_TASK_TYPE_PATTERNS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("debugging", ("debug", "fix", "error", "exception", "traceback", "stack trace", "bug", "crash")),
    ("code_generation", ("implement", "write a function", "write code", "create an api", "scaffold", "generate code")),
    ("review", ("review", "audit", "critique", "evaluate", "assess")),
    ("proof_or_calculation", ("prove", "solve", "calculate", "compute", "derive", "integral")),
    ("summarization", ("summarize", "summary", "tldr", "abstract", "condense")),
    ("analysis", ("analyze", "analyse", "compare", "investigate", "explain why")),
)

_COMPILED_PATTERNS: dict[str, list[tuple[re.Pattern[str], float]]] = {
    domain: [
        (re.compile(rf"\b{re.escape(term)}\b", re.IGNORECASE), weight)
        for term, weight in terms
    ]
    for domain, terms in _DOMAIN_KEYWORDS.items()
}


def normalize_domain(domain: str | None) -> str:
    """Normalize a domain label to lowercase snake_case."""
    if not domain:
        return "general"
    return re.sub(r"[\s\-]+", "_", domain.strip().lower())


def _infer_task_type(text: str) -> str:
    lowered = text.lower()
    for task_type, cues in _TASK_TYPE_PATTERNS:
        if any(cue in lowered for cue in cues):
            return task_type
    return "general_qa"


@dataclass(frozen=True)
class DomainClassification:
    primary_domain: str
    secondary_domain: str | None = None
    confidence: float = 0.0
    task_type: str = "general_qa"
    is_multi_domain: bool = False
    source: str = "heuristic"

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def classify_domain(
    text: str,
    *,
    explicit_domain: str | None = None,
) -> DomainClassification:
    """Classify a prompt into a primary/secondary domain with confidence score.

    If ``explicit_domain`` is supplied, it overrides automatic classification
    with confidence 1.0 and ``source="explicit"``.
    """
    task_type = _infer_task_type(text or "")

    if explicit_domain is not None and explicit_domain.strip():
        chosen = normalize_domain(explicit_domain)
        return DomainClassification(
            primary_domain=chosen,
            secondary_domain=None,
            confidence=1.0,
            task_type=task_type,
            is_multi_domain=False,
            source="explicit",
        )

    if not text or not text.strip():
        return DomainClassification(
            primary_domain="general",
            secondary_domain=None,
            confidence=0.2,
            task_type=task_type,
            is_multi_domain=False,
            source="heuristic",
        )

    scores: dict[str, float] = {}
    for domain, patterns in _COMPILED_PATTERNS.items():
        score = sum(weight for pattern, weight in patterns if pattern.search(text))
        if score > 0:
            scores[domain] = score

    if not scores:
        return DomainClassification(
            primary_domain="general",
            secondary_domain=None,
            confidence=0.2,
            task_type=task_type,
            is_multi_domain=False,
            source="heuristic",
        )

    ranked = sorted(scores.items(), key=lambda item: item[1], reverse=True)
    primary_domain, top_score = ranked[0]
    total_score = sum(scores.values())

    dominance = top_score / total_score if total_score > 0 else 0.0
    strength = min(1.0, top_score / 3.0)
    confidence = round(max(0.0, min(1.0, 0.55 * dominance + 0.45 * strength)), 4)

    secondary_domain: str | None = None
    is_multi_domain = False
    if len(ranked) > 1:
        cand_domain, second_score = ranked[1]
        if second_score >= 1.5 and (second_score / top_score) >= 0.45:
            secondary_domain = cand_domain
            is_multi_domain = True

    return DomainClassification(
        primary_domain=primary_domain,
        secondary_domain=secondary_domain,
        confidence=confidence,
        task_type=task_type,
        is_multi_domain=is_multi_domain,
        source="heuristic",
    )
