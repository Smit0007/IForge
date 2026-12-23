"""Evaluation and promotion gate framework for domain-specific fine-tuning.

Compares a base model against a candidate fine-tuned adapter on an identical
held-out benchmark dataset (never training data), tracks the 10 canonical DSFT
evaluation dimensions, and enforces an explicit human-in-the-loop promotion
gate.
"""

from __future__ import annotations

import hashlib
import json
from collections.abc import Sequence
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from typing import Any

EVALUATION_DIMENSIONS: tuple[str, ...] = (
    "domain_accuracy",
    "instruction_following",
    "output_consistency",
    "reasoning_quality",
    "hallucination_rate",
    "rag_groundedness",
    "citation_correctness",
    "latency_ms",
    "token_consumption",
    "regression_delta",
)

# Higher is better for these quality dimensions.
HIGHER_IS_BETTER_DIMENSIONS: frozenset[str] = frozenset(
    {
        "domain_accuracy",
        "instruction_following",
        "output_consistency",
        "reasoning_quality",
        "rag_groundedness",
        "citation_correctness",
        "regression_delta",
    }
)

# Lower is better for these risk/cost dimensions.
LOWER_IS_BETTER_DIMENSIONS: frozenset[str] = frozenset(
    {
        "hallucination_rate",
        "latency_ms",
        "token_consumption",
    }
)

# Quality dimensions included when computing regression_delta.
QUALITY_DIMENSIONS: tuple[str, ...] = (
    "domain_accuracy",
    "instruction_following",
    "output_consistency",
    "reasoning_quality",
    "rag_groundedness",
    "citation_correctness",
)


@dataclass(frozen=True)
class BenchmarkExample:
    """Single held-out benchmark example with scored outputs."""

    example_id: str
    prompt: str
    expected_answer: str
    domain_accuracy: float
    instruction_following: float
    output_consistency: float
    reasoning_quality: float
    hallucination_rate: float
    rag_groundedness: float
    citation_correctness: float
    latency_ms: float
    token_consumption: float
    split: str = "test"
    is_training_data: bool = False

    def validate(self) -> None:
        if not self.example_id or not str(self.example_id).strip():
            raise ValueError("BenchmarkExample.example_id must be non-empty")
        if self.split.strip().lower() == "train" or self.is_training_data:
            raise ValueError(
                f"Training data detected in benchmark example {self.example_id!r}; "
                "benchmarking must use held-out evaluation examples only."
            )


@dataclass(frozen=True)
class PromotionThresholds:
    """Configurable thresholds for the DSFT promotion gate."""

    min_domain_accuracy: float = 0.75
    min_instruction_following: float = 0.80
    min_output_consistency: float = 0.75
    min_reasoning_quality: float = 0.70
    max_hallucination_rate: float = 0.05
    min_rag_groundedness: float = 0.80
    min_citation_correctness: float = 0.80
    max_latency_ms: float = 5000.0
    max_token_consumption: float = 4096.0
    # Maximum allowed drop on any quality dimension (positive number, e.g. 0.02 = 2%).
    max_regression_tolerance: float = 0.02
    # Maximum allowed increase in hallucination rate.
    max_hallucination_increase: float = 0.01

    def to_dict(self) -> dict[str, float]:
        return asdict(self)


@dataclass(frozen=True)
class EvaluationReport:
    """JSON-serializable evaluation report comparing base model vs adapter."""

    dataset_version: str
    dataset_checksum: str
    base_model: str
    adapter_id: str
    adapter_version: str
    timestamp: str
    sample_count: int
    human_approved: bool
    can_promote: bool
    rejection_reasons: list[str]
    base_metrics: dict[str, float]
    adapter_metrics: dict[str, float]
    deltas: dict[str, float]
    per_dimension_comparison: dict[str, dict[str, Any]]
    thresholds: dict[str, float] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    def to_json(self, indent: int = 2) -> str:
        return json.dumps(self.to_dict(), indent=indent, sort_keys=True)


def compute_dataset_checksum(examples: Sequence[BenchmarkExample]) -> str:
    """Compute a deterministic SHA-256 checksum over benchmark example IDs and inputs."""
    hasher = hashlib.sha256()
    for ex in examples:
        payload = json.dumps(
            {
                "example_id": ex.example_id,
                "prompt": ex.prompt,
                "expected_answer": ex.expected_answer,
                "split": ex.split,
            },
            sort_keys=True,
        )
        hasher.update(payload.encode("utf-8"))
        hasher.update(b"\n")
    return hasher.hexdigest()


def _aggregate_metrics(examples: Sequence[BenchmarkExample]) -> dict[str, float]:
    n = len(examples)
    if n == 0:
        raise ValueError("Benchmark dataset must contain at least one example")
    return {
        "domain_accuracy": round(sum(e.domain_accuracy for e in examples) / n, 4),
        "instruction_following": round(sum(e.instruction_following for e in examples) / n, 4),
        "output_consistency": round(sum(e.output_consistency for e in examples) / n, 4),
        "reasoning_quality": round(sum(e.reasoning_quality for e in examples) / n, 4),
        "hallucination_rate": round(sum(e.hallucination_rate for e in examples) / n, 4),
        "rag_groundedness": round(sum(e.rag_groundedness for e in examples) / n, 4),
        "citation_correctness": round(sum(e.citation_correctness for e in examples) / n, 4),
        "latency_ms": round(sum(e.latency_ms for e in examples) / n, 4),
        "token_consumption": round(sum(e.token_consumption for e in examples) / n, 4),
    }


def _verify_identical_datasets(
    base_examples: Sequence[BenchmarkExample],
    adapter_examples: Sequence[BenchmarkExample],
) -> str:
    if not base_examples or not adapter_examples:
        raise ValueError("Both base_examples and adapter_examples must be non-empty")
    if len(base_examples) != len(adapter_examples):
        raise ValueError(
            f"Dataset size mismatch: base has {len(base_examples)} examples, "
            f"adapter has {len(adapter_examples)} examples."
        )

    for base_ex, adapter_ex in zip(base_examples, adapter_examples):
        base_ex.validate()
        adapter_ex.validate()
        if base_ex.example_id != adapter_ex.example_id:
            raise ValueError(
                f"Dataset mismatch: expected example_id {base_ex.example_id!r}, "
                f"got {adapter_ex.example_id!r}."
            )
        if base_ex.prompt != adapter_ex.prompt or base_ex.expected_answer != adapter_ex.expected_answer:
            raise ValueError(
                f"Dataset content mismatch for example_id {base_ex.example_id!r}."
            )

    base_checksum = compute_dataset_checksum(base_examples)
    adapter_checksum = compute_dataset_checksum(adapter_examples)
    if base_checksum != adapter_checksum:
        raise ValueError(
            f"Dataset checksum mismatch: base={base_checksum}, adapter={adapter_checksum}."
        )
    return base_checksum


def evaluate_promotion_gate(
    *,
    base_metrics: dict[str, float],
    adapter_metrics: dict[str, float],
    thresholds: PromotionThresholds,
    human_approved: bool,
) -> tuple[bool, list[str], dict[str, float], dict[str, dict[str, Any]]]:
    """Evaluate all 10 dimensions and determine whether promotion is allowed."""
    deltas: dict[str, float] = {}
    for dim in EVALUATION_DIMENSIONS:
        if dim == "regression_delta":
            continue
        deltas[dim] = round(adapter_metrics[dim] - base_metrics[dim], 4)

    # Worst (most negative) delta across quality dimensions.
    regression_delta = round(min(deltas[dim] for dim in QUALITY_DIMENSIONS), 4)
    deltas["regression_delta"] = regression_delta
    base_metrics_with_reg = {**base_metrics, "regression_delta": 0.0}
    adapter_metrics_with_reg = {**adapter_metrics, "regression_delta": regression_delta}

    rejection_reasons: list[str] = []

    def _check_min(dim: str, min_val: float) -> bool:
        passed = adapter_metrics_with_reg[dim] >= min_val
        if not passed:
            rejection_reasons.append(
                f"{dim} ({adapter_metrics_with_reg[dim]:.4f}) is below minimum threshold ({min_val:.4f})"
            )
        return passed

    def _check_max(dim: str, max_val: float) -> bool:
        passed = adapter_metrics_with_reg[dim] <= max_val
        if not passed:
            rejection_reasons.append(
                f"{dim} ({adapter_metrics_with_reg[dim]:.4f}) exceeds maximum threshold ({max_val:.4f})"
            )
        return passed

    dimension_passed: dict[str, bool] = {
        "domain_accuracy": _check_min("domain_accuracy", thresholds.min_domain_accuracy),
        "instruction_following": _check_min("instruction_following", thresholds.min_instruction_following),
        "output_consistency": _check_min("output_consistency", thresholds.min_output_consistency),
        "reasoning_quality": _check_min("reasoning_quality", thresholds.min_reasoning_quality),
        "hallucination_rate": _check_max("hallucination_rate", thresholds.max_hallucination_rate),
        "rag_groundedness": _check_min("rag_groundedness", thresholds.min_rag_groundedness),
        "citation_correctness": _check_min("citation_correctness", thresholds.min_citation_correctness),
        "latency_ms": _check_max("latency_ms", thresholds.max_latency_ms),
        "token_consumption": _check_max("token_consumption", thresholds.max_token_consumption),
        "regression_delta": True,
    }

    # Regression checks on quality dimensions.
    for dim in QUALITY_DIMENSIONS:
        if deltas[dim] < -thresholds.max_regression_tolerance:
            dimension_passed[dim] = False
            dimension_passed["regression_delta"] = False
            rejection_reasons.append(
                f"Regression on {dim} ({deltas[dim]:+.4f}) exceeds tolerance "
                f"(-{thresholds.max_regression_tolerance:.4f})"
            )

    # Hallucination increase check.
    if deltas["hallucination_rate"] > thresholds.max_hallucination_increase:
        dimension_passed["hallucination_rate"] = False
        rejection_reasons.append(
            f"hallucination_rate increased by {deltas['hallucination_rate']:+.4f}, "
            f"exceeding tolerance (+{thresholds.max_hallucination_increase:.4f})"
        )

    # Explicit human approval requirement.
    if not human_approved:
        rejection_reasons.append("Explicit human approval is required before promotion")

    threshold_map: dict[str, float] = {
        "domain_accuracy": thresholds.min_domain_accuracy,
        "instruction_following": thresholds.min_instruction_following,
        "output_consistency": thresholds.min_output_consistency,
        "reasoning_quality": thresholds.min_reasoning_quality,
        "hallucination_rate": thresholds.max_hallucination_rate,
        "rag_groundedness": thresholds.min_rag_groundedness,
        "citation_correctness": thresholds.min_citation_correctness,
        "latency_ms": thresholds.max_latency_ms,
        "token_consumption": thresholds.max_token_consumption,
        "regression_delta": -thresholds.max_regression_tolerance,
    }

    per_dimension_comparison: dict[str, dict[str, Any]] = {}
    for dim in EVALUATION_DIMENSIONS:
        direction = "higher_is_better" if dim in HIGHER_IS_BETTER_DIMENSIONS else "lower_is_better"
        per_dimension_comparison[dim] = {
            "base": base_metrics_with_reg[dim],
            "adapter": adapter_metrics_with_reg[dim],
            "delta": deltas[dim],
            "direction": direction,
            "threshold": threshold_map[dim],
            "passed": dimension_passed[dim],
        }

    can_promote = len(rejection_reasons) == 0
    return can_promote, rejection_reasons, deltas, per_dimension_comparison


def run_benchmark(
    *,
    dataset_version: str,
    base_model: str,
    adapter_id: str,
    adapter_version: str,
    base_examples: Sequence[BenchmarkExample],
    adapter_examples: Sequence[BenchmarkExample],
    thresholds: PromotionThresholds | None = None,
    human_approved: bool = False,
    timestamp: str | None = None,
) -> EvaluationReport:
    """Run base-vs-adapter evaluation on identical held-out benchmark examples."""
    if not dataset_version or not base_model or not adapter_id or not adapter_version:
        raise ValueError(
            "dataset_version, base_model, adapter_id, and adapter_version must be non-empty"
        )

    dataset_checksum = _verify_identical_datasets(base_examples, adapter_examples)
    active_thresholds = thresholds or PromotionThresholds()

    base_metrics = _aggregate_metrics(base_examples)
    adapter_metrics = _aggregate_metrics(adapter_examples)

    can_promote, rejection_reasons, deltas, per_dimension_comparison = evaluate_promotion_gate(
        base_metrics=base_metrics,
        adapter_metrics=adapter_metrics,
        thresholds=active_thresholds,
        human_approved=human_approved,
    )

    regression_delta = deltas["regression_delta"]
    report_timestamp = timestamp or datetime.now(timezone.utc).isoformat()

    return EvaluationReport(
        dataset_version=dataset_version,
        dataset_checksum=dataset_checksum,
        base_model=base_model,
        adapter_id=adapter_id,
        adapter_version=adapter_version,
        timestamp=report_timestamp,
        sample_count=len(base_examples),
        human_approved=human_approved,
        can_promote=can_promote,
        rejection_reasons=rejection_reasons,
        base_metrics={**base_metrics, "regression_delta": 0.0},
        adapter_metrics={**adapter_metrics, "regression_delta": regression_delta},
        deltas=deltas,
        per_dimension_comparison=per_dimension_comparison,
        thresholds=active_thresholds.to_dict(),
    )
