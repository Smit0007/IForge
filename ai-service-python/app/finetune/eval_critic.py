"""Held-out evaluation critic for comparing baseline vs candidate fine-tuned models."""

from __future__ import annotations

import json
from collections.abc import Sequence
from pathlib import Path
from typing import Any

_POSITIVE_TOKENS = frozenset({"1", "true", "yes", "approved", "approve", "pass", "passed", "positive"})
_NEGATIVE_TOKENS = frozenset({"0", "false", "no", "rejected", "reject", "fail", "failed", "negative"})


def _to_binary(value: Any) -> int:
    if isinstance(value, bool):
        return 1 if value else 0
    if isinstance(value, (int, float)):
        return 1 if value >= 0.5 else 0
    text = str(value or "").strip().lower()
    if text in _POSITIVE_TOKENS:
        return 1
    if text in _NEGATIVE_TOKENS:
        return 0
    raise ValueError(f"Cannot normalize label to binary class: {value!r}")


def compute_classification_metrics(y_true: Sequence[Any], y_pred: Sequence[Any]) -> dict[str, Any]:
    """Compute precision, recall, f1, accuracy, and confusion counts."""
    if len(y_true) != len(y_pred):
        raise ValueError("y_true and y_pred must have the same length")
    if not y_true:
        return {
            "precision": 0.0,
            "recall": 0.0,
            "f1": 0.0,
            "accuracy": 0.0,
            "tp": 0,
            "fp": 0,
            "tn": 0,
            "fn": 0,
            "total": 0,
        }

    tp = fp = tn = fn = 0
    for truth_raw, pred_raw in zip(y_true, y_pred):
        truth = _to_binary(truth_raw)
        pred = _to_binary(pred_raw)
        if truth == 1 and pred == 1:
            tp += 1
        elif truth == 0 and pred == 1:
            fp += 1
        elif truth == 0 and pred == 0:
            tn += 1
        else:
            fn += 1

    total = len(y_true)
    precision = tp / (tp + fp) if (tp + fp) > 0 else 0.0
    recall = tp / (tp + fn) if (tp + fn) > 0 else 0.0
    f1 = (2.0 * precision * recall / (precision + recall)) if (precision + recall) > 0 else 0.0
    accuracy = (tp + tn) / total
    return {
        "precision": round(precision, 4),
        "recall": round(recall, 4),
        "f1": round(f1, 4),
        "accuracy": round(accuracy, 4),
        "tp": tp,
        "fp": fp,
        "tn": tn,
        "fn": fn,
        "total": total,
    }


def load_eval_jsonl(path: str | Path) -> list[dict[str, Any]]:
    """Load non-empty JSONL records from disk."""
    records: list[dict[str, Any]] = []
    with Path(path).open("r", encoding="utf-8") as handle:
        for line in handle:
            stripped = line.strip()
            if not stripped:
                continue
            records.append(json.loads(stripped))
    return records


def evaluate_critic(
    *,
    y_true: Sequence[Any],
    baseline_pred: Sequence[Any],
    candidate_pred: Sequence[Any],
    min_f1: float = 0.80,
    min_delta_f1: float = 0.0,
) -> dict[str, Any]:
    """Compare baseline vs candidate predictions and decide promotion against ``min_f1``."""
    baseline = compute_classification_metrics(y_true, baseline_pred)
    candidate = compute_classification_metrics(y_true, candidate_pred)
    delta_f1 = round(candidate["f1"] - baseline["f1"], 4)

    if candidate["f1"] < min_f1:
        promote = False
        reason = f"Candidate F1 {candidate['f1']:.4f} is below min_f1 gate {min_f1:.4f}."
    elif delta_f1 < min_delta_f1:
        promote = False
        reason = f"Candidate F1 delta {delta_f1:+.4f} is below required {min_delta_f1:+.4f}."
    else:
        promote = True
        reason = (
            f"Candidate promoted: F1 {candidate['f1']:.4f} >= {min_f1:.4f} "
            f"(delta {delta_f1:+.4f} vs baseline {baseline['f1']:.4f})."
        )

    return {
        "baseline": baseline,
        "candidate": candidate,
        "delta_f1": delta_f1,
        "min_f1": round(float(min_f1), 4),
        "promote": promote,
        "reason": reason,
    }


def evaluate_jsonl_file(
    path: str | Path,
    *,
    min_f1: float = 0.80,
    min_delta_f1: float = 0.0,
) -> dict[str, Any]:
    """Evaluate a held-out JSONL file with ``label``/``expected``, ``baseline_pred``, ``candidate_pred``."""
    rows = load_eval_jsonl(path)
    y_true = [r.get("label", r.get("expected")) for r in rows]
    baseline_pred = [r.get("baseline_pred") for r in rows]
    candidate_pred = [r.get("candidate_pred") for r in rows]
    return evaluate_critic(
        y_true=y_true,
        baseline_pred=baseline_pred,
        candidate_pred=candidate_pred,
        min_f1=min_f1,
        min_delta_f1=min_delta_f1,
    )
